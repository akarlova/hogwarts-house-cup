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
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static com.akarlova.hogwartshousecup.entity.PointTransactionType.BONUS;
import static com.akarlova.hogwartshousecup.entity.PointTransactionType.PENALTY;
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
    private final ScoringService scoring;
    private final FinalizationService finalization;
    private final DashboardService dashboard;
    private final PublishedResults published;
    private final ActivityService activities;
    private final UserRepository users;
    private final HouseRepository houses;
    private final HouseService houseManagement;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    @Autowired
    CompetitionConcurrencyTests(CompetitionService competitions, ScoringService scoring, FinalizationService finalization,
                                DashboardService dashboard, PublishedResults published, ActivityService activities, UserRepository users,
                                HouseRepository houses, HouseService houseManagement,
                                JdbcTemplate jdbc, PlatformTransactionManager transactionManager) {
        this.competitions = competitions;
        this.scoring = scoring;
        this.finalization = finalization;
        this.dashboard = dashboard;
        this.published = published;
        this.activities = activities;
        this.users = users;
        this.houses = houses;
        this.houseManagement = houseManagement;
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
        assertEquals(1, successfulCalls(first, second));
    }

    @Test
    void houseDeletionWaitsForActivationAndCannotRemoveACanonicalHouse() throws Exception {
        Fixture fixture = createFixture("house-lock", false);
        long unreferenced = houses.findByCode(HouseCode.HUFFLEPUFF).orElseThrow().getId();
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch ready = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var activation = executor.submit(() -> transactions.executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM competitions WHERE id = ? FOR UPDATE", Long.class, fixture.competition());
                jdbc.execute("LOCK TABLE houses IN SHARE MODE");
                locked.countDown();
                await(ready);
                competitions.start(fixture.headmaster(), fixture.competition());
            }));
            var deletion = executor.submit(() -> {
                await(locked);
                return attempt(() -> houseManagement.delete(fixture.headmaster(), unreferenced), ready, locked).call();
            });
            activation.get(15, TimeUnit.SECONDS);
            assertEquals(0, deletion.get(15, TimeUnit.SECONDS));
            assertTrue(houses.existsById(unreferenced));
        } finally {
            clean(fixture);
        }
    }

    @Test
    void finishAndProfessorScoringSerializeInBothLockOrders() throws Exception {
        for (boolean finishFirst : List.of(true, false)) {
            Fixture fixture = createFixture();
            try {
                Runnable finish = () -> finalization.finishScoring(fixture.headmaster(), fixture.competition(), true);
                Runnable score = () -> award(fixture);
                CountDownLatch locked = new CountDownLatch(1);
                CountDownLatch ready = new CountDownLatch(1);
                try (var executor = Executors.newFixedThreadPool(2)) {
                    var leader = executor.submit(() -> transactions.executeWithoutResult(status -> {
                        jdbc.queryForObject("SELECT id FROM competitions WHERE id = ? FOR UPDATE",
                                Long.class, fixture.competition());
                        locked.countDown();
                        await(ready);
                        (finishFirst ? finish : score).run();
                    }));
                    var follower = executor.submit(() -> {
                        await(locked);
                        return attempt(finishFirst ? score : finish, ready, locked).call();
                    });
                    leader.get(15, TimeUnit.SECONDS);
                    assertEquals(finishFirst ? 0 : 1, follower.get(15, TimeUnit.SECONDS));
                }
                assertEquals(finishFirst ? 0L : 1L, standalonePoints(fixture));
                var events = dashboard.eventsAfter(fixture.competition(), 2, 10).events();
                assertEquals(finishFirst ? List.of("SCORING_FINISHED") : List.of("SCORE_CHANGED", "SCORING_FINISHED"),
                        events.stream().map(DashboardService.Event::kind).toList());
            } finally {
                clean(fixture);
            }
        }
    }

    @Test
    void finishAndOrdinaryActivityCreationSerializeInBothLockOrders() throws Exception {
        for (boolean finishFirst : List.of(true, false)) {
            Fixture fixture = createFixture();
            try {
                Runnable finish = () -> finalization.finishScoring(fixture.headmaster(), fixture.competition(), true);
                Runnable create = () -> activities.create(fixture.headmaster(), fixture.competition(), QUIZ, null,
                        List.of(fixture.professor()));
                CountDownLatch locked = new CountDownLatch(1);
                CountDownLatch ready = new CountDownLatch(1);
                try (var executor = Executors.newFixedThreadPool(2)) {
                    var leader = executor.submit(() -> transactions.executeWithoutResult(status -> {
                        jdbc.queryForObject("SELECT id FROM competitions WHERE id = ? FOR UPDATE",
                                Long.class, fixture.competition());
                        locked.countDown();
                        await(ready);
                        (finishFirst ? finish : create).run();
                    }));
                    var follower = executor.submit(() -> {
                        await(locked);
                        return attempt(finishFirst ? create : finish, ready, locked).call();
                    });
                    leader.get(15, TimeUnit.SECONDS);
                    assertEquals(finishFirst ? 0 : 1, follower.get(15, TimeUnit.SECONDS));
                }
                assertEquals(finishFirst ? 1L : 2L, jdbc.queryForObject(
                        "SELECT count(*) FROM activities WHERE competition_id = ?", Long.class, fixture.competition()));
            } finally {
                clean(fixture);
            }
        }
    }

    @Test
    void concurrentRevealsCreateOneRevisionAndOnePublicationEvent() throws Exception {
        Fixture fixture = createFixture();
        try {
            award(fixture);
            finalization.finishScoring(fixture.headmaster(), fixture.competition(), true);
            long previewSequence = finalization.previewResult(fixture.headmaster(), fixture.competition()).sequence();
            Runnable reveal = () -> finalization.reveal(fixture.headmaster(), fixture.competition(), previewSequence);
            assertOneWinner(reveal, reveal);
            assertEquals(1, published.history(fixture.competition(), null, 10).size());
            assertEquals(List.of(1L), dashboard.eventsAfter(fixture.competition(), 0, 10).events().stream()
                    .filter(event -> event.kind().equals("RESULT_PUBLISHED")).map(DashboardService.Event::resultRevision).toList());
        } finally {
            clean(fixture);
        }
    }

    @Test
    void failedPublicationEventRollsBackRevisionStateAndAudit() {
        Fixture fixture = createFixture();
        try {
            award(fixture);
            finalization.finishScoring(fixture.headmaster(), fixture.competition(), true);
            var before = dashboard.snapshot(fixture.competition());
            long auditBefore = auditCount(fixture);
            reserveEventSequence(fixture, before.sequence() + 1);
            assertThrows(DataIntegrityViolationException.class,
                    () -> finalization.reveal(fixture.headmaster(), fixture.competition(), before.sequence()));
            assertEquals(before, dashboard.snapshot(fixture.competition()));
            assertEquals(auditBefore, auditCount(fixture));
            assertTrue(published.history(fixture.competition(), null, 10).isEmpty());
        } finally {
            clean(fixture);
        }
    }

    @Test
    void failedEqualizationEventRollsBackAllBonusesAuditAndCursor() {
        Fixture fixture = createFixture();
        try {
            award(fixture);
            var preview = finalization.previewEqualization(fixture.headmaster(), fixture.competition());
            var before = dashboard.snapshot(fixture.competition());
            long auditBefore = auditCount(fixture);
            reserveEventSequence(fixture, preview.sequence() + 2);
            assertThrows(DataIntegrityViolationException.class,
                    () -> finalization.equalize(fixture.headmaster(), fixture.competition(), preview.sequence(), "Equalize"));
            assertEquals(before, dashboard.snapshot(fixture.competition()));
            assertEquals(auditBefore, auditCount(fixture));
            assertEquals(1L, standalonePoints(fixture));
            assertEquals(List.of(1L, 2L, 3L, 5L), sequences(fixture));
        } finally {
            clean(fixture);
        }
    }

    @Test
    void repeatableReadKeepsDashboardScoresAndCursorAtSameCommittedState() throws Exception {
        Fixture fixture = createFixture();
        try (var executor = Executors.newSingleThreadExecutor()) {
            TransactionTemplate read = new TransactionTemplate(transactions.getTransactionManager());
            read.setReadOnly(true);
            read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
            read.executeWithoutResult(status -> {
                long cursorBefore = cursor(fixture);
                try {
                    executor.submit(() -> award(fixture)).get(15, TimeUnit.SECONDS);
                } catch (Exception exception) {
                    throw new AssertionError(exception);
                }
                var snapshot = dashboard.snapshot(fixture.competition());
                assertEquals(cursorBefore, snapshot.sequence());
                assertEquals(0L, snapshot.currentScores().get(HouseCode.GRYFFINDOR));
                assertTrue(dashboard.eventsAfter(fixture.competition(), cursorBefore, 10).events().isEmpty());
            });
            var latest = dashboard.snapshot(fixture.competition());
            assertEquals(3L, latest.sequence());
            assertEquals(20L, latest.currentScores().get(HouseCode.GRYFFINDOR));
        } finally {
            clean(fixture);
        }
    }

    private void award(Fixture fixture) {
        scoring.recordStandalone(fixture.professor(), fixture.competition(),
                new ScoringService.StandaloneRequest(fixture.firstHouse(), BONUS, 20, "Teamwork", "finalization-award"));
    }

    private void reserveEventSequence(Fixture fixture, long sequence) {
        jdbc.update("""
                INSERT INTO score_events (competition_id, sequence, kind, occurred_at)
                VALUES (?, ?, 'TEST_COLLISION', CURRENT_TIMESTAMP)
                """, fixture.competition(), sequence);
    }

    private long auditCount(Fixture fixture) {
        return jdbc.queryForObject("SELECT count(*) FROM point_operation_audit WHERE competition_id = ?",
                Long.class, fixture.competition());
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new AssertionError(exception);
        }
    }

    @Test
    void concurrentRetriesShareOneAcceptedOperation() throws Exception {
        Fixture fixture = createFixture();
        try {
            var request = new ScoringService.StandaloneRequest(fixture.firstHouse(), BONUS, 20, "Teamwork", "same-request");
            var responses = new ConcurrentLinkedQueue<ScoringService.StandaloneResult>();
            Runnable submit = () -> responses.add(scoring.recordStandalone(fixture.professor(), fixture.competition(), request));
            assertEquals(2, successfulCalls(submit, submit));
            assertEquals(1, responses.stream().filter(ScoringService.StandaloneResult::replayed).count());
            assertEquals(1, responses.stream().map(ScoringService.StandaloneResult::originallyAccepted).distinct().count());
            assertEquals(1L, standalonePoints(fixture));
            assertEquals(1L, acceptedRequests(fixture));
            assertEquals(List.of(1L, 2L, 3L), sequences(fixture));
            assertEquals(3L, cursor(fixture));
        } finally {
            clean(fixture);
        }
    }

    @Test
    void concurrentDistinctRequestsUseCommittedSignedTotals() throws Exception {
        Fixture fixture = createFixture();
        try {
            var bonus = new ScoringService.StandaloneRequest(fixture.firstHouse(), BONUS, 20, "Teamwork", "bonus");
            var penalty = new ScoringService.StandaloneRequest(fixture.firstHouse(), PENALTY, -30, "Late arrival", "penalty");
            assertEquals(2, successfulCalls(
                    () -> scoring.recordStandalone(fixture.professor(), fixture.competition(), bonus),
                    () -> scoring.recordStandalone(fixture.professor(), fixture.competition(), penalty)));
            assertEquals(2L, standalonePoints(fixture));
            assertEquals(2L, acceptedRequests(fixture));
            assertEquals(List.of(1L, 2L, 3L, 4L), sequences(fixture));
            var totals = jdbc.queryForList("""
                    SELECT resulting_score FROM score_events WHERE competition_id = ?
                    AND kind = 'SCORE_CHANGED' ORDER BY sequence
                    """, Long.class, fixture.competition());
            assertEquals(2, totals.size());
            assertTrue(List.of(20L, -30L).contains(totals.getFirst()));
            assertEquals(-10L, totals.getLast());
            assertEquals(4L, cursor(fixture));
        } finally {
            clean(fixture);
        }
    }

    @Test
    void failedScoringEventRollsBackTheAcceptedRequestAndAllowsRetry() {
        Fixture fixture = createFixture();
        try {
            var request = new ScoringService.StandaloneRequest(fixture.firstHouse(), BONUS, 20, "Teamwork", "retry");
            jdbc.update("""
                    INSERT INTO score_events (competition_id, sequence, kind, occurred_at)
                    VALUES (?, 3, 'TEST_COLLISION', CURRENT_TIMESTAMP)
                    """, fixture.competition());
            assertThrows(DataIntegrityViolationException.class,
                    () -> scoring.recordStandalone(fixture.professor(), fixture.competition(), request));
            assertEquals(0L, standalonePoints(fixture));
            assertEquals(0L, acceptedRequests(fixture));
            assertEquals(2L, cursor(fixture));

            jdbc.update("DELETE FROM score_events WHERE competition_id = ? AND kind = 'TEST_COLLISION'", fixture.competition());
            var accepted = scoring.recordStandalone(fixture.professor(), fixture.competition(), request);
            assertTrue(!accepted.replayed());
            assertEquals(1L, standalonePoints(fixture));
            assertEquals(1L, acceptedRequests(fixture));
            assertEquals(List.of(1L, 2L, 3L), sequences(fixture));
            assertEquals(3L, cursor(fixture));
        } finally {
            clean(fixture);
        }
    }

    private long standalonePoints(Fixture fixture) {
        return jdbc.queryForObject("SELECT count(*) FROM point_transactions WHERE competition_id = ?",
                Long.class, fixture.competition());
    }

    private long acceptedRequests(Fixture fixture) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM point_operation_audit
                WHERE competition_id = ? AND action = 'STANDALONE_SCORE_ACCEPTED'
                """, Long.class, fixture.competition());
    }

    private int successfulCalls(Runnable first, Runnable second) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var firstCall = executor.submit(attempt(first, ready, go));
            var secondCall = executor.submit(attempt(second, ready, go));
            boolean bothReady = ready.await(10, TimeUnit.SECONDS);
            go.countDown();
            assertTrue(bothReady);
            return firstCall.get(15, TimeUnit.SECONDS) + secondCall.get(15, TimeUnit.SECONDS);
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
            jdbc.update("DELETE FROM competition_result_revisions WHERE competition_id = ?", fixture.competition());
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
