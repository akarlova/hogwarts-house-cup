package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.Activity;
import com.akarlova.hogwartshousecup.entity.Competition;
import com.akarlova.hogwartshousecup.entity.PointTransaction;
import com.akarlova.hogwartshousecup.entity.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.INVALID_INPUT;

@Component
class CompetitionJournal {

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    CompetitionJournal(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    void audit(Competition competition, Long operationId, User actor, String action,
               Map<String, ?> before, Map<String, ?> after) {
        audit(competition, operationId, actor, action, before, after, null, null);
    }

    void audit(Competition competition, Long operationId, User actor, String action,
               Map<String, ?> before, Map<String, ?> after, String reason, String requestId) {
        jdbc.update("""
                INSERT INTO point_operation_audit
                    (competition_id, point_transaction_id, actor_id, action, occurred_at,
                     before_values, after_values, reason, request_id)
                VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP, CAST(? AS jsonb), CAST(? AS jsonb), ?, ?)
                """, competition.getId(), operationId, actor.getId(), action,
                before == null ? null : json.writeValueAsString(before),
                after == null ? null : json.writeValueAsString(after), reason, requestId);
    }

    Optional<ScoringService.Receipt> acceptedStandalone(long competitionId, long actorId, String requestId) {
        return jdbc.query("""
                SELECT after_values -> 'receipt' AS receipt
                FROM point_operation_audit
                WHERE competition_id = ? AND actor_id = ? AND request_id = ?
                  AND action = 'STANDALONE_SCORE_ACCEPTED'
                """, (row, index) -> json.readValue(row.getString("receipt"), ScoringService.Receipt.class),
                competitionId, actorId, requestId).stream().findFirst();
    }

    Page<ScoringService.AuditEntry> auditHistory(long competitionId, Pageable pageable) {
        Sort sort = pageable.getSort().and(Sort.by(Sort.Direction.DESC, "id"));
        String orderBy = sort.stream().map(order -> auditColumn(order.getProperty()) + " " + order.getDirection())
                .collect(Collectors.joining(", "));
        List<ScoringService.AuditEntry> entries = jdbc.query("""
                SELECT id, point_transaction_id, actor_id, action, occurred_at,
                       before_values, after_values, reason, request_id
                FROM point_operation_audit WHERE competition_id = ?
                ORDER BY %s LIMIT ? OFFSET ?
                """.formatted(orderBy), (row, index) -> new ScoringService.AuditEntry(
                row.getLong("id"), row.getObject("point_transaction_id", Long.class), row.getLong("actor_id"),
                row.getString("action"), instant(row), snapshot(row, "before_values"),
                snapshot(row, "after_values"), row.getString("reason"), row.getString("request_id")),
                competitionId, pageable.getPageSize(), pageable.getOffset());
        long total = jdbc.queryForObject("SELECT count(*) FROM point_operation_audit WHERE competition_id = ?",
                Long.class, competitionId);
        return new PageImpl<>(entries, pageable, total);
    }

    private static String auditColumn(String property) {
        return switch (property) {
            case "id" -> "id";
            case "occurredAt" -> "occurred_at";
            case "action" -> "action";
            default -> throw new ServiceException(INVALID_INPUT, "Unsupported audit sort field");
        };
    }

    private static Instant instant(ResultSet row) throws SQLException {
        return row.getObject("occurred_at", OffsetDateTime.class).toInstant();
    }

    private JsonNode snapshot(ResultSet row, String column) throws SQLException {
        String value = row.getString(column);
        return value == null ? null : json.readTree(value);
    }

    void competitionEvent(Competition competition, String kind, Long revision) {
        jdbc.update("""
                INSERT INTO score_events (competition_id, sequence, kind, occurred_at, competition_status, result_revision)
                VALUES (?, ?, ?, CURRENT_TIMESTAMP, ?, ?)
                """, competition.getId(), nextSequence(competition), kind, competition.getStatus().name(), revision);
    }

    void activityEvent(Activity activity, String kind) {
        Competition competition = activity.getCompetition();
        jdbc.update("""
                INSERT INTO score_events (competition_id, sequence, kind, occurred_at, activity_id)
                VALUES (?, ?, ?, CURRENT_TIMESTAMP, ?)
                """, competition.getId(), nextSequence(competition), kind, activity.getId());
    }

    void scoreChanged(PointTransaction point, long resultingScore) {
        scoreChanged(point, point.getDeltaPoints(), resultingScore);
    }

    void scoreChanged(PointTransaction point, long delta, long resultingScore) {
        Competition competition = point.getCompetition();
        jdbc.update("""
                INSERT INTO score_events (competition_id, sequence, kind, occurred_at, activity_id,
                    house_code, delta_points, resulting_score)
                VALUES (?, ?, 'SCORE_CHANGED', CURRENT_TIMESTAMP, ?, ?, ?, ?)
                """, competition.getId(), nextSequence(competition),
                point.getActivity() == null ? null : point.getActivity().getId(),
                point.getHouse().getCode().name(), delta, resultingScore);
    }

    private long nextSequence(Competition competition) {
        try {
            return competition.nextEventSequence();
        } catch (ArithmeticException exception) {
            throw new ServiceException(CONFLICT, "Event sequence exceeds the supported range");
        }
    }

    static Map<String, Object> pointSnapshot(PointTransaction point) {
        Map<String, Object> data = new HashMap<>();
        data.put("competitionId", point.getCompetition().getId());
        data.put("activityId", point.getActivity() == null ? null : point.getActivity().getId());
        data.put("houseId", point.getHouse().getId());
        data.put("houseCode", point.getHouse().getCode());
        data.put("authorId", point.getUser().getId());
        data.put("type", point.getType());
        data.put("deltaPoints", point.getDeltaPoints());
        data.put("comment", point.getComment());
        data.put("createdAt", point.getCreatedAt());
        data.put("updatedAt", point.getUpdatedAt());
        data.put("updatedBy", point.getUpdatedBy() == null ? null : point.getUpdatedBy().getId());
        return data;
    }
}
