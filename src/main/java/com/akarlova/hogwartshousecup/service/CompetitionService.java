package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.Competition;
import com.akarlova.hogwartshousecup.entity.CompetitionSettings;
import com.akarlova.hogwartshousecup.entity.CompetitionStatus;
import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.repository.ActivityRepository;
import com.akarlova.hogwartshousecup.repository.CompetitionRepository;
import com.akarlova.hogwartshousecup.repository.CompetitionSettingsRepository;
import com.akarlova.hogwartshousecup.repository.HouseRepository;
import com.akarlova.hogwartshousecup.repository.PointTransactionRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;

import static com.akarlova.hogwartshousecup.entity.CompetitionStatus.CREATED;
import static com.akarlova.hogwartshousecup.entity.CompetitionStatus.FINALIZING;
import static com.akarlova.hogwartshousecup.entity.CompetitionStatus.IN_PROGRESS;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.NOT_FOUND;

@Service
@Validated
@Transactional(readOnly = true)
public class CompetitionService {

    public record Details(@NotBlank @Size(max = 120) String name, @NotNull LocalDate gameDate) {
    }

    public record View(long id, String name, LocalDate gameDate, CompetitionStatus status, long createdBy,
                       Instant startedAt, Instant finishedAt, Long finishedBy, Long latestPublishedRevision) {
    }

    public record Presentation(boolean soundEnabled, boolean ceremonyMusicEnabled,
                               @Size(max = 100) String gryffindorTeamLabel, @Size(max = 100) String slytherinTeamLabel,
                               @Size(max = 100) String ravenclawTeamLabel, @Size(max = 100) String hufflepuffTeamLabel) {
    }

    private final CompetitionAccess access;
    private final CompetitionRepository competitions;
    private final CompetitionSettingsRepository settings;
    private final ActivityRepository activities;
    private final HouseRepository houses;
    private final PointTransactionRepository points;
    private final CompetitionJournal journal;
    private final JdbcTemplate jdbc;

    CompetitionService(CompetitionAccess access, CompetitionRepository competitions,
                       CompetitionSettingsRepository settings, ActivityRepository activities,
                       HouseRepository houses, PointTransactionRepository points,
                       CompetitionJournal journal, JdbcTemplate jdbc) {
        this.access = access;
        this.competitions = competitions;
        this.settings = settings;
        this.activities = activities;
        this.houses = houses;
        this.points = points;
        this.journal = journal;
        this.jdbc = jdbc;
    }

    @Transactional
    public View create(long actorId, @NotNull @Valid Details details) {
        User actor = access.headmaster(actorId);
        Competition competition = competitions.save(new Competition(details.name(), details.gameDate(), actor));
        settings.save(new CompetitionSettings(competition));
        return view(competition);
    }

    public View read(long actorId, long competitionId) {
        access.approved(actorId);
        return competitions.findById(competitionId).map(CompetitionService::view)
                .orElseThrow(() -> new ServiceException(NOT_FOUND, "Competition not found"));
    }

    public Page<View> list(long actorId, Pageable pageable) {
        access.approved(actorId);
        return competitions.findAll(pageable).map(CompetitionService::view);
    }

    @Transactional
    public View update(long actorId, long competitionId, @NotNull @Valid Details details) {
        Competition competition = access.lock(competitionId);
        access.headmaster(actorId);
        requireDraft(competition);
        competition.updateDetails(details.name(), details.gameDate());
        return view(competition);
    }

    @Transactional
    public void delete(long actorId, long competitionId) {
        Competition competition = access.lock(competitionId);
        access.headmaster(actorId);
        requireDraft(competition);
        if (points.existsByCompetitionId(competitionId)) {
            throw new ServiceException(CONFLICT, "A competition with scoring history cannot be deleted");
        }
        settings.deleteById(competitionId);
        activities.deleteAll(activities.findAllByCompetitionIdOrderById(competitionId));
        competitions.delete(competition);
        try {
            competitions.flush();
        } catch (DataIntegrityViolationException exception) {
            throw new ServiceException(CONFLICT, "A competition with preserved references cannot be deleted");
        }
    }

    public Presentation readSettings(long actorId, long competitionId) {
        access.headmaster(actorId);
        return presentation(getSettings(competitionId));
    }

    @Transactional
    public Presentation updateSettings(long actorId, long competitionId, @NotNull @Valid Presentation input) {
        Competition competition = access.lock(competitionId);
        access.headmaster(actorId);
        requireDraft(competition);
        CompetitionSettings stored = getSettings(competitionId);
        stored.updatePresentation(input.soundEnabled(), input.ceremonyMusicEnabled(), input.gryffindorTeamLabel(),
                input.slytherinTeamLabel(), input.ravenclawTeamLabel(), input.hufflepuffTeamLabel());
        return presentation(stored);
    }

    @Transactional
    public View start(long actorId, long competitionId) {
        Competition competition = access.lock(competitionId);
        User actor = access.headmaster(actorId);
        requireDraft(competition);
        if (houses.count() != HouseCode.values().length || !settings.existsById(competitionId)) {
            throw new ServiceException(CONFLICT, "Four canonical houses and competition settings are required");
        }
        competitions.flush();
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM activities WHERE competition_id = ?)
                  AND NOT EXISTS (
                    SELECT 1 FROM activities a WHERE a.competition_id = ? AND
                      (a.status <> 'PENDING' OR a.tie_breaker OR NOT EXISTS
                        (SELECT 1 FROM activity_houses ah WHERE ah.activity_id = a.id)))
                  AND NOT EXISTS (
                    SELECT 1 FROM activities a
                    JOIN activity_professors ap ON ap.activity_id = a.id
                    JOIN users u ON u.id = ap.user_id
                    WHERE a.competition_id = ? AND (u.role <> 'PROFESSOR' OR u.status <> 'APPROVED'))
                """, Boolean.class, competitionId, competitionId, competitionId))) {
            throw new ServiceException(CONFLICT, "Planned activities require participants and approved professor assignments");
        }
        if (competitions.existsByStatusIn(Set.of(IN_PROGRESS, FINALIZING))) {
            throw new ServiceException(CONFLICT, "Another competition is active");
        }
        competition.start(Instant.now());
        try {
            competitions.flush();
        } catch (DataIntegrityViolationException exception) {
            if (exception.getCause() instanceof ConstraintViolationException violation
                    && "competitions_single_active_uk".equals(violation.getConstraintName())) {
                throw new ServiceException(CONFLICT, "Another competition is active");
            }
            throw exception;
        }
        journal.audit(competition, null, actor, "COMPETITION_STARTED",
                Map.of("status", CREATED), Map.of("status", IN_PROGRESS));
        journal.competitionStarted(competition);
        return view(competition);
    }

    private CompetitionSettings getSettings(long competitionId) {
        return settings.findById(competitionId)
                .orElseThrow(() -> new ServiceException(NOT_FOUND, "Competition settings not found"));
    }

    private static void requireDraft(Competition competition) {
        if (competition.getStatus() != CREATED) {
            throw new ServiceException(CONFLICT, "The competition must be a draft");
        }
    }

    private static View view(Competition competition) {
        return new View(competition.getId(), competition.getName(), competition.getGameDate(), competition.getStatus(),
                competition.getCreatedBy().getId(), competition.getStartedAt(), competition.getFinishedAt(),
                competition.getFinishedBy() == null ? null : competition.getFinishedBy().getId(),
                competition.getLatestPublishedRevision());
    }

    private static Presentation presentation(CompetitionSettings settings) {
        return new Presentation(settings.isSoundEnabled(), settings.isCeremonyMusicEnabled(),
                settings.getGryffindorTeamLabel(), settings.getSlytherinTeamLabel(),
                settings.getRavenclawTeamLabel(), settings.getHufflepuffTeamLabel());
    }
}
