package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.Competition;
import com.akarlova.hogwartshousecup.entity.CompetitionStatus;
import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.repository.CompetitionRepository;
import com.akarlova.hogwartshousecup.repository.CompetitionSettingsRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.akarlova.hogwartshousecup.entity.CompetitionStatus.CREATED;
import static com.akarlova.hogwartshousecup.entity.CompetitionStatus.FINALIZING;
import static com.akarlova.hogwartshousecup.entity.CompetitionStatus.IN_PROGRESS;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.INVALID_INPUT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.NOT_FOUND;

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class DashboardService {

    public record Snapshot(long competitionId, String competitionName, LocalDate gameDate, CompetitionStatus status,
                           CompetitionService.Presentation presentation, Map<HouseCode, Long> currentScores,
                           long sequence, Long latestPublishedRevision, PublishedResults.Revision publishedResult) {
    }

    public record Event(long sequence, String kind, Instant occurredAt, Long activityId, HouseCode house,
                        Long deltaPoints, Long resultingScore, CompetitionStatus competitionStatus, Long resultRevision) {
    }

    public record EventBatch(long competitionId, List<Event> events, long nextCursor, long latestSequence,
                             boolean hasMore, boolean resyncRequired) {
    }

    private final CompetitionRepository competitions;
    private final CompetitionSettingsRepository settings;
    private final CompetitionScores scores;
    private final PublishedResults published;
    private final JdbcTemplate jdbc;

    DashboardService(CompetitionRepository competitions, CompetitionSettingsRepository settings,
                     CompetitionScores scores, PublishedResults published, JdbcTemplate jdbc) {
        this.competitions = competitions;
        this.settings = settings;
        this.scores = scores;
        this.published = published;
        this.jdbc = jdbc;
    }

    public Optional<Snapshot> currentSnapshot() {
        return competitions.findFirstByStatusIn(Set.of(IN_PROGRESS, FINALIZING))
                .or(competitions::findFirstByLatestPublishedRevisionIsNotNullOrderByFinishedAtDescIdDesc)
                .or(() -> competitions.findFirstByStatusOrderByIdDesc(CREATED))
                .map(this::snapshotOf);
    }

    public Snapshot snapshot(long competitionId) {
        return snapshotOf(findCompetition(competitionId));
    }

    public EventBatch eventsAfter(long competitionId, long after, int limit) {
        if (after < 0 || limit < 1 || limit > 100) {
            throw new ServiceException(INVALID_INPUT, "Use a nonnegative cursor and a limit from 1 to 100");
        }
        long latest = findCompetition(competitionId).getEventSequence();
        if (after > latest) {
            return new EventBatch(competitionId, List.of(), after, latest, false, true);
        }
        List<Event> events = jdbc.query("""
                SELECT sequence, kind, occurred_at, activity_id, house_code, delta_points,
                       resulting_score, competition_status, result_revision
                FROM score_events WHERE competition_id = ? AND sequence > ?
                ORDER BY sequence LIMIT ?
                """, (row, index) -> {
            String house = row.getString("house_code");
            String status = row.getString("competition_status");
            return new Event(row.getLong("sequence"), row.getString("kind"),
                    row.getObject("occurred_at", OffsetDateTime.class).toInstant(), row.getObject("activity_id", Long.class),
                    house == null ? null : HouseCode.valueOf(house), row.getObject("delta_points", Long.class),
                    row.getObject("resulting_score", Long.class), status == null ? null : CompetitionStatus.valueOf(status),
                    row.getObject("result_revision", Long.class));
        }, competitionId, after, limit);
        long next = events.isEmpty() ? after : events.getLast().sequence();
        return new EventBatch(competitionId, List.copyOf(events), next, latest, next < latest, false);
    }

    private Snapshot snapshotOf(Competition competition) {
        long id = competition.getId();
        Long revision = competition.getLatestPublishedRevision();
        CompetitionService.Presentation presentation = settings.findById(id).map(CompetitionService::presentation)
                .orElseThrow(() -> new ServiceException(NOT_FOUND, "Competition settings not found"));
        return new Snapshot(id, competition.getName(), competition.getGameDate(), competition.getStatus(), presentation,
                Collections.unmodifiableMap(scores.totals(id)), competition.getEventSequence(), revision,
                revision == null ? null : published.find(id, revision)
                        .orElseThrow(() -> new ServiceException(NOT_FOUND, "Published result revision not found")));
    }

    private Competition findCompetition(long id) {
        return competitions.findById(id).orElseThrow(() -> new ServiceException(NOT_FOUND, "Competition not found"));
    }
}
