package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.Activity;
import com.akarlova.hogwartshousecup.entity.Competition;
import com.akarlova.hogwartshousecup.entity.PointTransaction;
import com.akarlova.hogwartshousecup.entity.User;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;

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
        jdbc.update("""
                INSERT INTO point_operation_audit
                    (competition_id, point_transaction_id, actor_id, action, occurred_at, before_values, after_values)
                VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP, CAST(? AS jsonb), CAST(? AS jsonb))
                """, competition.getId(), operationId, actor.getId(), action,
                before == null ? null : json.writeValueAsString(before),
                after == null ? null : json.writeValueAsString(after));
    }

    void competitionStarted(Competition competition) {
        jdbc.update("""
                INSERT INTO score_events (competition_id, sequence, kind, occurred_at, competition_status)
                VALUES (?, ?, 'COMPETITION_STARTED', CURRENT_TIMESTAMP, ?)
                """, competition.getId(), nextSequence(competition), competition.getStatus().name());
    }

    void activityEvent(Activity activity, String kind) {
        Competition competition = activity.getCompetition();
        jdbc.update("""
                INSERT INTO score_events (competition_id, sequence, kind, occurred_at, activity_id)
                VALUES (?, ?, ?, CURRENT_TIMESTAMP, ?)
                """, competition.getId(), nextSequence(competition), kind, activity.getId());
    }

    void scoreChanged(PointTransaction point, long resultingScore) {
        Competition competition = point.getCompetition();
        jdbc.update("""
                INSERT INTO score_events (competition_id, sequence, kind, occurred_at, activity_id,
                    house_code, delta_points, resulting_score)
                VALUES (?, ?, 'SCORE_CHANGED', CURRENT_TIMESTAMP, ?, ?, ?, ?)
                """, competition.getId(), nextSequence(competition), point.getActivity().getId(),
                point.getHouse().getCode().name(), point.getDeltaPoints(), resultingScore);
    }

    private long nextSequence(Competition competition) {
        try {
            return competition.nextEventSequence();
        } catch (ArithmeticException exception) {
            throw new ServiceException(CONFLICT, "Event sequence exceeds the supported range");
        }
    }
}
