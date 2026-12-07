package com.akarlova.hogwartshousecup.repository;

import com.akarlova.hogwartshousecup.entity.Competition;
import com.akarlova.hogwartshousecup.entity.House;
import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.entity.PointTransaction;
import com.akarlova.hogwartshousecup.entity.PointTransactionType;
import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.entity.UserRole;
import com.akarlova.hogwartshousecup.entity.UserStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TechnicalPersistenceTests {

    private static final LocalDate GAME_DATE = LocalDate.of(2026, 12, 20);
    private static final Instant STARTED_AT = Instant.parse("2026-12-20T17:00:00Z");
    private static final Instant FINISHED_AT = Instant.parse("2026-12-20T19:00:00Z");

    private final JdbcTemplate jdbc;
    private final CompetitionRepository competitions;
    private final UserRepository users;
    private final HouseRepository houses;
    private final PointTransactionRepository points;

    private User actor;
    private Competition competition;

    @Autowired
    TechnicalPersistenceTests(JdbcTemplate jdbc, CompetitionRepository competitions, UserRepository users,
                              HouseRepository houses, PointTransactionRepository points) {
        this.jdbc = jdbc;
        this.competitions = competitions;
        this.users = users;
        this.houses = houses;
        this.points = points;
    }

    @BeforeEach
    void createCompetition() {
        actor = users.save(new User("test-audit-headmaster", "synthetic-test-hash", UserRole.HEADMASTER,
                UserStatus.APPROVED, null, false));
        competition = competitions.save(new Competition("Test competition", GAME_DATE, actor));
    }

    @Test
    void retainsAuditAndRequestIdAfterStandaloneTransactionIsDeleted() {
        House house = houses.findByCode(HouseCode.GRYFFINDOR).orElseThrow();
        PointTransaction bonus = points.saveAndFlush(new PointTransaction(competition, null, house, actor,
                10, PointTransactionType.BONUS, "Teamwork"));
        jdbc.update("""
                INSERT INTO point_operation_audit (competition_id, point_transaction_id, actor_id, action,
                    occurred_at, after_values, request_id)
                VALUES (?, ?, ?, 'POINT_CREATED', CURRENT_TIMESTAMP, jsonb_build_object('deltaPoints', 10), ?)
                """, competition.getId(), bonus.getId(), actor.getId(), "test-request");
        jdbc.update("""
                INSERT INTO point_operation_audit (competition_id, point_transaction_id, actor_id, action,
                    occurred_at, before_values, reason)
                VALUES (?, ?, ?, 'POINT_DELETED', CURRENT_TIMESTAMP,
                    jsonb_build_object('deltaPoints', 10, 'authorId', CAST(? AS bigint)), ?)
                """, competition.getId(), bonus.getId(), actor.getId(), actor.getId(), "Duplicate award");

        points.delete(bonus);
        points.flush();

        assertFalse(points.existsById(bonus.getId()));
        assertEquals("10", jdbc.queryForObject("""
                SELECT after_values ->> 'deltaPoints' FROM point_operation_audit
                WHERE competition_id = ? AND request_id = ?
                """, String.class, competition.getId(), "test-request"));
        assertEquals(Map.of("actor_id", actor.getId(), "author_id", actor.getId().toString(),
                "previous_delta", "10", "reason", "Duplicate award"), jdbc.queryForMap("""
                SELECT actor_id, before_values ->> 'authorId' AS author_id,
                    before_values ->> 'deltaPoints' AS previous_delta, reason
                FROM point_operation_audit
                WHERE competition_id = ? AND point_transaction_id = ? AND action = 'POINT_DELETED'
                """, competition.getId(), bonus.getId()));
    }

    @Test
    void supportsOrderedEventsAndIndependentCompetitionSequences() {
        Competition other = competitions.save(new Competition("Other competition", GAME_DATE, actor));
        insertScoreEvent(competition, 1, 10, 10);
        insertScoreEvent(other, 1, 4, 4);
        insertScoreEvent(competition, 2, -15, -5);

        assertEquals(List.of(10L, -15L), jdbc.queryForList("""
                SELECT delta_points FROM score_events
                WHERE competition_id = ? AND sequence > ? ORDER BY sequence LIMIT 10
                """, Long.class, competition.getId(), 0));
        assertEquals(List.of(-5L), jdbc.queryForList("""
                SELECT resulting_score FROM score_events
                WHERE competition_id = ? AND sequence > ? ORDER BY sequence LIMIT 10
                """, Long.class, competition.getId(), 1));
        assertEquals(4L, jdbc.queryForObject("""
                SELECT resulting_score FROM score_events WHERE competition_id = ? AND sequence = 1
                """, Long.class, other.getId()));
    }

    @Test
    void rejectsDuplicateEventSequence() {
        insertScoreEvent(competition, 1, 10, 10);

        assertConstraint("23505", "score_events_pk", assertThrows(DataIntegrityViolationException.class,
                () -> insertScoreEvent(competition, 1, -2, 8)));
    }

    @Test
    void preservesEarlierResultAfterReopeningAndStoringLaterRevision() {
        competition.start(STARTED_AT);
        competition.finishScoring();
        insertRevision(1, "SINGLE_WINNER", -1, -9, -5, -3);
        competition.markFinished(FINISHED_AT, actor, 1);
        competitions.flush();
        Map<String, Object> first = jdbc.queryForMap("""
                SELECT * FROM competition_result_revisions WHERE competition_id = ? AND revision = 1
                """, competition.getId());
        assertEquals(actor.getId(), first.get("published_by"));
        assertEquals("SINGLE_WINNER", first.get("result_type"));
        assertEquals(-1L, first.get("gryffindor_score"));

        competition.reopenForCorrection();
        competitions.flush();
        assertEquals(1L, competition.getLatestPublishedRevision());
        insertRevision(2, "ALL_HOUSES_WIN", -1, -1, -1, -1);
        competition.markFinished(FINISHED_AT.plusSeconds(60), actor, 2);
        competitions.flush();

        List<Map<String, Object>> revisions = jdbc.queryForList("""
                SELECT * FROM competition_result_revisions WHERE competition_id = ? ORDER BY revision
                """, competition.getId());
        assertEquals(2, revisions.size());
        assertEquals(first, revisions.getFirst());
        assertEquals("ALL_HOUSES_WIN", revisions.getLast().get("result_type"));
        assertEquals(-1L, revisions.getLast().get("slytherin_score"));
        assertEquals(2L, jdbc.queryForObject("""
                SELECT latest_published_revision FROM competitions WHERE id = ?
                """, Long.class, competition.getId()));
    }

    @Test
    void rejectsDuplicateResultRevision() {
        insertRevision(1, "SHARED_WIN", 8, 8, 0, 0);

        assertConstraint("23505", "competition_result_revisions_pk", assertThrows(DataIntegrityViolationException.class,
                () -> insertRevision(1, "SINGLE_WINNER", 9, 8, 0, 0)));
    }

    @Test
    void rejectsEventReferencingRevisionFromAnotherCompetition() {
        insertRevision(1, "SINGLE_WINNER", 5, 0, 0, 0);
        Competition other = competitions.save(new Competition("Other competition", GAME_DATE, actor));

        assertConstraint("23503", "score_events_result_revision_fk", assertThrows(DataIntegrityViolationException.class,
                () -> jdbc.update("""
                        INSERT INTO score_events (competition_id, sequence, kind, occurred_at, result_revision)
                        VALUES (?, 1, 'RESULT_PUBLISHED', CURRENT_TIMESTAMP, 1)
                        """, other.getId())));
    }

    private void insertScoreEvent(Competition target, long sequence, long delta, long resultingScore) {
        jdbc.update("""
                INSERT INTO score_events (competition_id, sequence, kind, occurred_at,
                    house_code, delta_points, resulting_score)
                VALUES (?, ?, 'SCORE_CHANGED', CURRENT_TIMESTAMP, 'GRYFFINDOR', ?, ?)
                """, target.getId(), sequence, delta, resultingScore);
    }

    private void insertRevision(long revision, String type, long gryffindor, long slytherin,
                                long ravenclaw, long hufflepuff) {
        jdbc.update("""
                INSERT INTO competition_result_revisions (competition_id, revision, published_at, published_by,
                    result_type, gryffindor_score, slytherin_score, ravenclaw_score, hufflepuff_score)
                VALUES (?, ?, CURRENT_TIMESTAMP, ?, ?, ?, ?, ?, ?)
                """, competition.getId(), revision, actor.getId(), type, gryffindor, slytherin, ravenclaw, hufflepuff);
    }

    private void assertConstraint(String sqlState, String constraint, DataIntegrityViolationException exception) {
        PSQLException cause = assertInstanceOf(PSQLException.class, exception.getMostSpecificCause());
        assertEquals(sqlState, cause.getSQLState());
        assertEquals(constraint, cause.getServerErrorMessage().getConstraint());
    }
}
