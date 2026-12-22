package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.Competition;
import com.akarlova.hogwartshousecup.entity.CompetitionStatus;
import com.akarlova.hogwartshousecup.entity.House;
import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.entity.PointTransaction;
import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.repository.ActivityRepository;
import com.akarlova.hogwartshousecup.repository.CompetitionRepository;
import com.akarlova.hogwartshousecup.repository.HouseRepository;
import com.akarlova.hogwartshousecup.repository.PointTransactionRepository;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.akarlova.hogwartshousecup.entity.ActivityStatus.COMPLETED;
import static com.akarlova.hogwartshousecup.entity.CompetitionStatus.FINALIZING;
import static com.akarlova.hogwartshousecup.entity.CompetitionStatus.FINISHED;
import static com.akarlova.hogwartshousecup.entity.CompetitionStatus.IN_PROGRESS;
import static com.akarlova.hogwartshousecup.entity.PointTransactionType.HEADMASTER_BONUS;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.NOT_FOUND;

@Service
@Validated
public class FinalizationService {

    public record FinishResult(long competitionId, long sequence, long unfinishedOrdinaryActivities) {
    }

    public record EqualizationLine(HouseCode house, long currentScore, long requiredBonus, long expectedScore) {
    }

    public record EqualizationPreview(long competitionId, long sequence, long target, List<EqualizationLine> houses) {
    }

    public record EqualizationResult(long competitionId, long sequence, int bonusesCreated,
                                     Map<HouseCode, Long> scores) {
    }

    public record ResultPreview(long competitionId, long sequence, PublishedResults.Outcome outcome) {
    }

    private final CompetitionAccess access;
    private final CompetitionRepository competitions;
    private final ActivityRepository activities;
    private final HouseRepository houses;
    private final PointTransactionRepository points;
    private final CompetitionScores scores;
    private final CompetitionJournal journal;
    private final PublishedResults published;

    FinalizationService(CompetitionAccess access, CompetitionRepository competitions, ActivityRepository activities,
                        HouseRepository houses, PointTransactionRepository points, CompetitionScores scores,
                        CompetitionJournal journal, PublishedResults published) {
        this.access = access;
        this.competitions = competitions;
        this.activities = activities;
        this.houses = houses;
        this.points = points;
        this.scores = scores;
        this.journal = journal;
        this.published = published;
    }

    @Transactional
    public FinishResult finishScoring(long actorId, long competitionId, boolean acknowledgeUnfinished) {
        Competition competition = access.lock(competitionId);
        User actor = access.headmaster(actorId);
        requireStatus(competition, IN_PROGRESS);
        requireResolvedTieBreakers(competitionId);
        long unfinished = activities.countByCompetitionIdAndTieBreakerFalseAndStatusNot(competitionId, COMPLETED);
        if (unfinished > 0 && !acknowledgeUnfinished) {
            throw new ServiceException(CONFLICT, "Acknowledge the unfinished ordinary activities before finishing scoring");
        }
        competition.finishScoring();
        journal.audit(competition, null, actor, "SCORING_FINISHED", Map.of("status", IN_PROGRESS),
                Map.of("status", FINALIZING, "unfinishedOrdinaryActivities", unfinished));
        journal.competitionEvent(competition, "SCORING_FINISHED", null);
        return new FinishResult(competitionId, competition.getEventSequence(), unfinished);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public EqualizationPreview previewEqualization(long actorId, long competitionId) {
        access.headmaster(actorId);
        Competition competition = readCompetition(competitionId);
        requireEqualizationState(competition);
        return equalizationPlan(competition);
    }

    @Transactional
    public EqualizationResult equalize(long actorId, long competitionId, long previewSequence,
                                       @NotBlank @Size(max = 1000) String reason) {
        Competition competition = access.lock(competitionId);
        User actor = access.headmaster(actorId);
        requireEqualizationState(competition);
        if (competition.getEventSequence() != previewSequence) {
            throw new ServiceException(CONFLICT, "The equalization preview is stale");
        }
        points.flush();
        EqualizationPreview plan = equalizationPlan(competition);
        Map<HouseCode, House> catalog = houses.findAll().stream().collect(Collectors.toMap(House::getCode, house -> house));
        if (catalog.size() != HouseCode.values().length) {
            throw new ServiceException(CONFLICT, "Equalization requires all four canonical houses");
        }
        String normalizedReason = reason.strip();
        List<PointTransaction> bonuses = new ArrayList<>();
        Map<HouseCode, Long> resulting = new EnumMap<>(HouseCode.class);
        for (EqualizationLine line : plan.houses()) {
            resulting.put(line.house(), line.expectedScore());
            if (line.requiredBonus() > 0) {
                bonuses.add(new PointTransaction(competition, null, catalog.get(line.house()), actor,
                        line.requiredBonus(), HEADMASTER_BONUS, normalizedReason));
            }
        }
        if (!bonuses.isEmpty()) {
            points.saveAllAndFlush(bonuses);
            for (PointTransaction bonus : bonuses) {
                journal.audit(competition, bonus.getId(), actor, "EQUALIZATION_BONUS_RECORDED",
                        null, CompetitionJournal.pointSnapshot(bonus), normalizedReason, null);
                journal.scoreChanged(bonus, plan.target());
            }
        }
        return new EqualizationResult(competitionId, competition.getEventSequence(), bonuses.size(),
                Collections.unmodifiableMap(resulting));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ResultPreview previewResult(long actorId, long competitionId) {
        access.headmaster(actorId);
        Competition competition = readCompetition(competitionId);
        requireStatus(competition, FINALIZING);
        return new ResultPreview(competitionId, competition.getEventSequence(),
                PublishedResults.determine(scores.totals(competitionId)));
    }

    @Transactional
    public PublishedResults.Revision reveal(long actorId, long competitionId, long previewSequence) {
        return reveal(actorId, competitionId, previewSequence, PublishedResults.CeremonyLanguage.EN);
    }

    @Transactional
    public PublishedResults.Revision reveal(long actorId, long competitionId, long previewSequence,
                                            PublishedResults.CeremonyLanguage ceremonyLanguage) {
        var language = ceremonyLanguage == null ? PublishedResults.CeremonyLanguage.EN : ceremonyLanguage;
        Competition competition = access.lock(competitionId);
        User actor = access.headmaster(actorId);
        requireStatus(competition, FINALIZING);
        if (competition.getEventSequence() != previewSequence) {
            throw new ServiceException(CONFLICT, "The result preview is stale");
        }
        requireResolvedTieBreakers(competitionId);
        if (competition.getLatestPublishedRevision() == null && !points.existsByCompetitionId(competitionId)
                && !activities.existsByCompetitionIdAndStatus(competitionId, COMPLETED)) {
            throw new ServiceException(CONFLICT, "A completed activity or recorded scoring operation is required to publish");
        }
        points.flush();
        PublishedResults.Outcome outcome = PublishedResults.determine(scores.totals(competitionId));
        long revision = nextRevision(competition.getLatestPublishedRevision());
        Instant publishedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        PublishedResults.Revision result = new PublishedResults.Revision(competitionId, revision, publishedAt, outcome, language);
        published.insert(result, actor.getId());
        competition.markFinished(publishedAt, actor, revision);
        competitions.flush();
        journal.audit(competition, null, actor, "RESULT_PUBLISHED", Map.of("status", FINALIZING),
                Map.of("status", FINISHED, "revision", revision, "type", outcome.type(), "ceremonyLanguage", language));
        journal.competitionEvent(competition, "RESULT_PUBLISHED", revision);
        return result;
    }

    @Transactional
    public void reopen(long actorId, long competitionId, @NotBlank String reason) {
        Competition competition = access.lock(competitionId);
        User actor = access.headmaster(actorId);
        requireStatus(competition, FINISHED);
        access.requireFreeActiveSlot();
        competition.reopenForCorrection();
        access.flushActiveTransition();
        journal.audit(competition, null, actor, "COMPETITION_REOPENED", Map.of("status", FINISHED),
                Map.of("status", FINALIZING), reason.strip(), null);
        journal.competitionEvent(competition, "COMPETITION_REOPENED", competition.getLatestPublishedRevision());
    }

    private EqualizationPreview equalizationPlan(Competition competition) {
        Map<HouseCode, Long> totals = scores.totals(competition.getId());
        long target = Collections.max(totals.values());
        List<EqualizationLine> lines = new ArrayList<>();
        for (HouseCode house : HouseCode.values()) {
            long current = totals.get(house);
            lines.add(new EqualizationLine(house, current, requiredBonus(target, current), target));
        }
        return new EqualizationPreview(competition.getId(), competition.getEventSequence(), target, List.copyOf(lines));
    }

    private Competition readCompetition(long id) {
        return competitions.findById(id).orElseThrow(() -> new ServiceException(NOT_FOUND, "Competition not found"));
    }

    private void requireResolvedTieBreakers(long competitionId) {
        if (activities.existsByCompetitionIdAndTieBreakerTrueAndStatusNot(competitionId, COMPLETED)) {
            throw new ServiceException(CONFLICT, "An unfinished tie-breaker must be resolved first");
        }
    }

    private static void requireStatus(Competition competition, CompetitionStatus status) {
        if (competition.getStatus() != status) {
            throw new ServiceException(CONFLICT, "The competition must be " + status);
        }
    }

    private static void requireEqualizationState(Competition competition) {
        if (competition.getStatus() != IN_PROGRESS && competition.getStatus() != FINALIZING) {
            throw new ServiceException(CONFLICT, "Equalization requires an active competition");
        }
    }

    private static long requiredBonus(long target, long current) {
        try {
            return Math.subtractExact(target, current);
        } catch (ArithmeticException exception) {
            throw new ServiceException(CONFLICT, "An equalization bonus exceeds the supported score range");
        }
    }

    private static long nextRevision(Long current) {
        try {
            return Math.incrementExact(current == null ? 0L : current);
        } catch (ArithmeticException exception) {
            throw new ServiceException(CONFLICT, "Published revision exceeds the supported range");
        }
    }
}
