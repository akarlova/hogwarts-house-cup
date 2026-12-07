package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.entity.UserRole;
import com.akarlova.hogwartshousecup.entity.UserStatus;
import com.akarlova.hogwartshousecup.repository.HouseRepository;
import com.akarlova.hogwartshousecup.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
class CompetitionConcurrencyTests {

    private static final ActivityService.Details QUIZ = new ActivityService.Details("Quiz", null, 10);

    private record Fixture(long headmaster, long professor, long competition, long activity, long firstHouse,
                           long secondHouse) {
    }

    @Test
    void concurrentCompetitionStartsProduceOneActiveCompetition() throws Exception {
        Fixture first = createFixture("first", false);
        try {
            Fixture second = createFixture("second", false);
            try {
                assertOneWinner(
                        () -> competitions.start(first.headmaster(), first.competition()),
                        () -> competitions.start(second.headmaster(), second.competition()));
                assertEquals(1L, jdbc.queryForObject("""
                        SELECT count(*) FROM competitions WHERE id IN (?, ?) AND status = 'IN_PROGRESS'
                        """, Long.class, first.competition(), second.competition()));
                assertEquals(1L, jdbc.queryForObject("""
                        SELECT count(*) FROM score_events WHERE competition_id IN (?, ?) AND kind = 'COMPETITION_STARTED'
                        """, Long.class, first.competition(), second.competition()));
            } finally {
                clean(second);
            }
        } finally {
            clean(first);
        }
    }

    private final CompetitionService competitions;
    private final ActivityService activities;
    private final UserRepository users;
    private final HouseRepository houses;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    @Autowired
    CompetitionConcurrencyTests(CompetitionService competitions, ActivityService activities, UserRepository users,
                                HouseRepository houses, JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.competitions = competitions;
        this.activities = activities;
        this.users = users;
        this.houses = houses;
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Test
    void concurrentSubmissionsProduceOneCompleteBatch() throws Exception {
        Fixture fixture = createFixture();
        try {
            assertOneWinner(
                    () -> activities.submit(fixture.professor(), fixture.competition(), fixture.activity(), results(fixture), null),
                    () -> activities.submit(fixture.headmaster(), fixture.competition(), fixture.activity(), results(fixture), null));
            assertEquals("COMPLETED", jdbc.queryForObject("SELECT status FROM activities WHERE id = ?", String.class, fixture.activity()));
            assertEquals(2L, jdbc.queryForObject(
                    "SELECT count(*) FROM point_transactions WHERE activity_id = ?", Long.class, fixture.activity()));
            assertEquals(2L, jdbc.queryForObject("""
                    SELECT count(*) FROM point_operation_audit
                    WHERE competition_id = ? AND action = 'ACTIVITY_SCORE_RECORDED'
                    """, Long.class, fixture.competition()));
            assertEquals(1L, jdbc.queryForObject("""
                    SELECT count(DISTINCT actor_id) FROM point_operation_audit
                    WHERE competition_id = ? AND action = 'ACTIVITY_SCORE_RECORDED'
                    """, Long.class, fixture.competition()));
            assertEquals(List.of(1L, 2L, 3L, 4L, 5L), sequences(fixture));
            assertEquals(5L, cursor(fixture));
        } finally {
            clean(fixture);
        }
    }

    @Test
    void concurrentTieBreakersProduceOneUnfinishedActivity() throws Exception {
        Fixture fixture = createFixture();
        try {
            assertOneWinner(
                    () -> activities.createTieBreaker(fixture.professor(), fixture.competition(), QUIZ, null),
                    () -> activities.createTieBreaker(fixture.headmaster(), fixture.competition(), QUIZ, List.of(fixture.professor())));
            assertEquals(1L, jdbc.queryForObject("""
                    SELECT count(*) FROM activities WHERE competition_id = ? AND tie_breaker AND status = 'PENDING'
                    """, Long.class, fixture.competition()));
            assertEquals(1L, jdbc.queryForObject("""
                    SELECT count(*) FROM point_operation_audit WHERE competition_id = ? AND action = 'TIE_BREAKER_CREATED'
                    """, Long.class, fixture.competition()));
        } finally {
            clean(fixture);
        }
    }

    @Test
    void rollsBackScoresAuditAndEarlierEventsWhenLaterEventInsertFails() {
        Fixture fixture = createFixture();
        try {
            jdbc.update("""
                    INSERT INTO score_events (competition_id, sequence, kind, occurred_at)
                    VALUES (?, 4, 'TEST_COLLISION', CURRENT_TIMESTAMP)
                    """, fixture.competition());
            long auditBefore = jdbc.queryForObject("SELECT count(*) FROM point_operation_audit WHERE competition_id = ?",
                    Long.class, fixture.competition());
            assertThrows(DataIntegrityViolationException.class,
                    () -> activities.submit(fixture.professor(), fixture.competition(), fixture.activity(), results(fixture), null));
            assertEquals(0L, jdbc.queryForObject(
                    "SELECT count(*) FROM point_transactions WHERE activity_id = ?", Long.class, fixture.activity()));
            assertEquals(auditBefore, jdbc.queryForObject("SELECT count(*) FROM point_operation_audit WHERE competition_id = ?",
                    Long.class, fixture.competition()));
            assertEquals(List.of(1L, 2L, 4L), sequences(fixture));
            assertEquals(2L, cursor(fixture));
            assertEquals("IN_PROGRESS", jdbc.queryForObject("SELECT status FROM activities WHERE id = ?", String.class, fixture.activity()));
        } finally {
            clean(fixture);
        }
    }

    private void assertOneWinner(Runnable first, Runnable second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var firstCall = executor.submit(attempt(first, ready, go));
            var secondCall = executor.submit(attempt(second, ready, go));
            boolean bothReady = ready.await(10, TimeUnit.SECONDS);
            go.countDown();
            assertTrue(bothReady);
            assertEquals(1, firstCall.get(15, TimeUnit.SECONDS) + secondCall.get(15, TimeUnit.SECONDS));
        }
    }

    private Callable<Integer> attempt(Runnable operation, CountDownLatch ready, CountDownLatch go) {
        return () -> {
            try {
                transactions.executeWithoutResult(status -> {
                    jdbc.queryForObject("SELECT txid_current()", Long.class);
                    ready.countDown();
                    try {
                        assertTrue(go.await(10, TimeUnit.SECONDS));
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        throw new AssertionError(exception);
                    }
                    operation.run();
                });
                return 1;
            } catch (ServiceException exception) {
                assertEquals(CONFLICT, exception.getKind());
                return 0;
            }
        };
    }

    private Fixture createFixture() {
        return createFixture("active", true);
    }

    private Fixture createFixture(String suffix, boolean active) {
        return transactions.execute(status -> {
            long headmaster = users.save(new User("test-race-headmaster-" + suffix, "synthetic-test-hash",
                    UserRole.HEADMASTER, UserStatus.APPROVED, null, false)).getId();
            long professor = users.save(new User("test-race-professor-" + suffix, "synthetic-test-hash",
                    UserRole.PROFESSOR, UserStatus.APPROVED, null, false)).getId();
            long competition = competitions.create(headmaster,
                    new CompetitionService.Details("Concurrent Cup", LocalDate.of(2026, 12, 20))).id();
            long first = houses.findByCode(HouseCode.GRYFFINDOR).orElseThrow().getId();
            long second = houses.findByCode(HouseCode.RAVENCLAW).orElseThrow().getId();
            long activity = activities.create(headmaster, competition, QUIZ, List.of(first, second), null).activity().id();
            if (active) {
                competitions.start(headmaster, competition);
                activities.start(headmaster, competition, activity);
            }
            return new Fixture(headmaster, professor, competition, activity, first, second);
        });
    }

    private List<ActivityService.Result> results(Fixture fixture) {
        return List.of(new ActivityService.Result(fixture.firstHouse(), 5), new ActivityService.Result(fixture.secondHouse(), 4));
    }

    private List<Long> sequences(Fixture fixture) {
        return jdbc.queryForList("SELECT sequence FROM score_events WHERE competition_id = ? ORDER BY sequence",
                Long.class, fixture.competition());
    }

    private long cursor(Fixture fixture) {
        return jdbc.queryForObject("SELECT event_sequence FROM competitions WHERE id = ?", Long.class, fixture.competition());
    }

    private void clean(Fixture fixture) {
        transactions.executeWithoutResult(status -> {
            jdbc.update("DELETE FROM score_events WHERE competition_id = ?", fixture.competition());
            jdbc.update("DELETE FROM point_operation_audit WHERE competition_id = ?", fixture.competition());
            jdbc.update("DELETE FROM point_transactions WHERE competition_id = ?", fixture.competition());
            jdbc.update("DELETE FROM activity_houses WHERE activity_id IN (SELECT id FROM activities WHERE competition_id = ?)",
                    fixture.competition());
            jdbc.update("DELETE FROM activity_professors WHERE activity_id IN (SELECT id FROM activities WHERE competition_id = ?)",
                    fixture.competition());
            jdbc.update("DELETE FROM activities WHERE competition_id = ?", fixture.competition());
            jdbc.update("DELETE FROM competition_settings WHERE competition_id = ?", fixture.competition());
            jdbc.update("DELETE FROM competitions WHERE id = ?", fixture.competition());
            jdbc.update("DELETE FROM users WHERE id IN (?, ?)", fixture.headmaster(), fixture.professor());
        });
    }
}
