package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.ActivityStatus;
import com.akarlova.hogwartshousecup.entity.CompetitionStatus;
import com.akarlova.hogwartshousecup.entity.House;
import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.entity.UserRole;
import com.akarlova.hogwartshousecup.entity.UserStatus;
import com.akarlova.hogwartshousecup.repository.HouseRepository;
import com.akarlova.hogwartshousecup.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static com.akarlova.hogwartshousecup.entity.HouseCode.GRYFFINDOR;
import static com.akarlova.hogwartshousecup.entity.HouseCode.SLYTHERIN;
import static com.akarlova.hogwartshousecup.entity.PointTransactionType.BONUS;
import static com.akarlova.hogwartshousecup.entity.PointTransactionType.PENALTY;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.FORBIDDEN;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.INVALID_INPUT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Transactional(isolation = Isolation.REPEATABLE_READ)
class FinalizationServiceTests {

    private static final ActivityService.Details QUIZ = new ActivityService.Details("Quiz", null, 10);

    private final CompetitionService competitions;
    private final ActivityService activities;
    private final FinalizationService finalization;
    private final ScoringService scoring;
    private final PublishedResults published;
    private final DashboardService dashboard;
    private final UserRepository users;
    private final HouseRepository houses;
    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    private final Map<HouseCode, Long> ids = new EnumMap<>(HouseCode.class);
    private long headmaster;
    private long professor;
    private long competition;
    private long activity;

    @Autowired
    FinalizationServiceTests(CompetitionService competitions, ActivityService activities, FinalizationService finalization,
                             ScoringService scoring, PublishedResults published, DashboardService dashboard,
                             UserRepository users, HouseRepository houses, JdbcTemplate jdbc, JsonMapper json) {
        this.competitions = competitions;
        this.activities = activities;
        this.finalization = finalization;
        this.scoring = scoring;
        this.published = published;
        this.dashboard = dashboard;
        this.users = users;
        this.houses = houses;
        this.jdbc = jdbc;
        this.json = json;
    }

    @BeforeEach
    void prepareCompetition() {
        headmaster = user("test-finalization-headmaster", UserRole.HEADMASTER);
        professor = user("test-finalization-professor", UserRole.PROFESSOR);
        for (House house : houses.findAll()) {
            ids.put(house.getCode(), house.getId());
        }
        competition = createCompetition("Finalization Cup");
        activity = createPlannedActivity(competition);
        competitions.start(headmaster, competition);
    }

    @Test
    void finishRequiresAuthorizationResolvedTieBreakersAndAcknowledgement() {
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> finalization.finishScoring(professor, competition, true)).getKind());
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> finalization.previewResult(professor, competition)).getKind());
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> finalization.previewEqualization(professor, competition)).getKind());
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> finalization.reveal(headmaster, competition, dashboard.snapshot(competition).sequence())).getKind());
        long tieBreaker = activities.createTieBreaker(professor, competition, QUIZ, null).activity().id();
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> finalization.finishScoring(headmaster, competition, true)).getKind());
        activities.delete(headmaster, competition, tieBreaker);
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> finalization.finishScoring(headmaster, competition, false)).getKind());

        var accepted = adjustment(professor, GRYFFINDOR, 8, "before-finish").originallyAccepted();
        var finished = finalization.finishScoring(headmaster, competition, true);
        assertEquals(1, finished.unfinishedOrdinaryActivities());
        assertEquals(ActivityStatus.PENDING, activities.read(professor, competition, activity).activity().status());
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> activities.start(professor, competition, activity)).getKind());
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> activities.createTieBreaker(professor, competition, QUIZ, null)).getKind());
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> adjustment(professor, GRYFFINDOR, 8, "new-adjustment")).getKind());
        assertEquals(accepted, adjustment(professor, GRYFFINDOR, 8, "before-finish").originallyAccepted());
        scoring.correct(headmaster, competition, accepted.operationId(), 6, "Recount");
        var snapshot = dashboard.snapshot(competition);
        assertEquals(CompetitionStatus.FINALIZING, snapshot.status());
        assertEquals(6L, snapshot.currentScores().get(GRYFFINDOR));
        assertNull(snapshot.publishedResult());
        assertTrue(published.latest(competition).isEmpty());
        assertEquals(List.of("SCORING_FINISHED", "SCORE_CHANGED"),
                dashboard.eventsAfter(competition, finished.sequence() - 1, 2).events().stream()
                        .map(DashboardService.Event::kind).toList());
    }

    @ParameterizedTest
    @CsvSource({"5,2,0,-4,5,3", "0,-4,-1,-2,0,3", "-1,-2,-3,-4,-1,3", "0,0,0,0,0,0"})
    void equalizesSignedScoresAndPublishesOnlyActualChanges(long g, long s, long r, long h, long target, int bonuses) {
        seed(g, s, r, h);
        if (target <= 0) {
            finalization.finishScoring(headmaster, competition, true);
        }
        long countBefore = count("point_transactions");
        long auditBefore = count("point_operation_audit");
        var snapshot = dashboard.snapshot(competition);
        var preview = finalization.previewEqualization(headmaster, competition);
        assertEquals(snapshot.sequence(), preview.sequence());
        assertEquals(target, preview.target());
        assertEquals(4, preview.houses().size());
        for (var line : preview.houses()) {
            assertEquals(snapshot.currentScores().get(line.house()), line.currentScore());
            assertEquals(target - line.currentScore(), line.requiredBonus());
            assertEquals(target, line.expectedScore());
        }
        assertEquals(countBefore, count("point_transactions"));
        assertEquals(auditBefore, count("point_operation_audit"));
        assertEquals(snapshot, dashboard.snapshot(competition));

        var result = finalization.equalize(headmaster, competition, preview.sequence(), "Equalize audited scores");
        assertEquals(bonuses, result.bonusesCreated());
        assertEquals(countBefore + bonuses, count("point_transactions"));
        assertEquals(auditBefore + bonuses, count("point_operation_audit"));
        assertEquals(preview.sequence() + bonuses, result.sequence());
        assertTrue(result.scores().values().stream().allMatch(score -> score == target));
        var events = dashboard.eventsAfter(competition, preview.sequence(), 10).events();
        assertEquals(bonuses, events.size());
        assertTrue(events.stream().allMatch(event -> event.resultingScore() == target && event.deltaPoints() > 0));
        assertEquals(result.scores(), dashboard.snapshot(competition).currentScores());
        assertTrue(published.latest(competition).isEmpty());
    }

    @Test
    void rejectsStaleEqualizationAndUnrepresentableBonus() {
        var preview = finalization.previewEqualization(headmaster, competition);
        adjustment(professor, GRYFFINDOR, Long.MAX_VALUE, "maximum");
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> finalization.equalize(headmaster, competition, preview.sequence(), "Stale")).getKind());
        adjustment(professor, SLYTHERIN, -1, "negative");
        long sequence = dashboard.snapshot(competition).sequence();
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> finalization.previewEqualization(headmaster, competition)).getKind());
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> finalization.equalize(headmaster, competition, sequence, "Overflow")).getKind());
        assertEquals(2, count("point_transactions"));
    }

    @ParameterizedTest
    @CsvSource({
            "5,2,0,-3,SINGLE_WINNER,1",
            "-1,-2,-3,-4,SINGLE_WINNER,1",
            "4,4,1,0,SHARED_WIN,2",
            "4,4,4,0,SHARED_WIN,3",
            "0,0,0,0,ALL_HOUSES_WIN,4"
    })
    void previewsAndPublishesDeterministicWinners(long g, long s, long r, long h,
                                                PublishedResults.ResultType type, int numberOfWinners) {
        seed(g, s, r, h);
        if (g == 0 && s == 0 && r == 0 && h == 0) {
            activities.start(professor, competition, activity);
            activities.submit(professor, competition, activity, List.of(new ActivityService.Result(ids.get(GRYFFINDOR), 0)), null);
        }
        finalization.finishScoring(headmaster, competition, true);
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> finalization.reveal(professor, competition, 0)).getKind());
        var preview = finalization.previewResult(headmaster, competition);
        assertEquals(type, preview.outcome().type());
        assertEquals(List.of(HouseCode.values()).subList(0, numberOfWinners), preview.outcome().winners());
        assertEquals(0, count("competition_result_revisions"));
        assertNull(dashboard.snapshot(competition).publishedResult());
        var result = finalization.reveal(headmaster, competition, preview.sequence());
        assertEquals(1, result.revision());
        assertEquals(preview.outcome(), result.outcome());
        assertEquals(result, published.latest(competition).orElseThrow());
        var snapshot = dashboard.currentSnapshot().orElseThrow();
        assertEquals(result, snapshot.publishedResult());
        assertEquals(CompetitionStatus.FINISHED, snapshot.status());
        var event = dashboard.eventsAfter(competition, preview.sequence(), 1).events().getFirst();
        assertEquals("RESULT_PUBLISHED", event.kind());
        assertEquals(1L, event.resultRevision());
        assertEquals(snapshot.sequence(), event.sequence());
        String publicData = json.writeValueAsString(List.of(snapshot, event));
        for (String privateField : List.of("actorId", "publishedBy", "passwordHash", "beforeValues", "afterValues")) {
            assertFalse(publicData.contains("\"" + privateField + "\""));
        }
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> finalization.reveal(headmaster, competition, dashboard.snapshot(competition).sequence())).getKind());
    }

    @Test
    void keepsOriginalPublishedResultVisibleWhileCorrectionChangesTheWinner() {
        long operation = adjustment(professor, GRYFFINDOR, 6, "First leader").originallyAccepted().operationId();
        adjustment(professor, SLYTHERIN, 4, "Second leader");
        finalization.finishScoring(headmaster, competition, true);
        var first = finalization.reveal(headmaster, competition, dashboard.snapshot(competition).sequence());
        long other = createCompetition("Other Cup");
        createPlannedActivity(other);
        competitions.start(headmaster, other);
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> finalization.reopen(headmaster, competition, "Slot occupied")).getKind());
        adjustmentIn(other, headmaster, GRYFFINDOR, 1, "Other score");
        finalization.finishScoring(headmaster, other, true);
        finalization.reveal(headmaster, other, finalization.previewResult(headmaster, other).sequence());
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> finalization.reopen(professor, competition, "Not authorized")).getKind());

        finalization.reopen(headmaster, competition, "Correct the published award");
        scoring.correct(headmaster, competition, operation, 2, "Recount");
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> adjustment(professor, GRYFFINDOR, 2, "After reopen")).getKind());
        var correction = dashboard.currentSnapshot().orElseThrow();
        assertEquals(CompetitionStatus.FINALIZING, correction.status());
        assertEquals(first, correction.publishedResult());
        assertEquals(2L, correction.currentScores().get(GRYFFINDOR));
        assertEquals(6L, correction.publishedResult().outcome().scores().get(GRYFFINDOR));
        var second = finalization.reveal(headmaster, competition, dashboard.snapshot(competition).sequence());
        assertEquals(2, second.revision());
        assertEquals(List.of(SLYTHERIN), second.outcome().winners());
        assertEquals(first, published.find(competition, 1).orElseThrow());
        assertEquals(List.of(second), published.history(competition, null, 1));
        assertEquals(List.of(first), published.history(competition, second.revision(), 1));
        assertEquals(List.of(1L, 2L), dashboard.eventsAfter(competition, 0, 100).events().stream()
                .filter(event -> event.kind().equals("RESULT_PUBLISHED")).map(DashboardService.Event::resultRevision).toList());
    }

    @Test
    void dashboardPagesUseExclusiveCursorAndAnUnplayedCompetitionCannotBePublished() {
        finalization.finishScoring(headmaster, competition, true);
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> finalization.reveal(headmaster, competition, dashboard.snapshot(competition).sequence())).getKind());
        var first = dashboard.eventsAfter(competition, 0, 1);
        var second = dashboard.eventsAfter(competition, first.nextCursor(), 1);
        assertTrue(first.hasMore());
        assertEquals("COMPETITION_STARTED", first.events().getFirst().kind());
        assertEquals("SCORING_FINISHED", second.events().getFirst().kind());
        assertFalse(second.hasMore());
        assertEquals(dashboard.snapshot(competition).sequence(), second.nextCursor());
        assertTrue(dashboard.eventsAfter(competition, 100, 1).resyncRequired());
        assertEquals(INVALID_INPUT, assertThrows(ServiceException.class,
                () -> dashboard.eventsAfter(competition, 0, 101)).getKind());
    }

    private long user(String username, UserRole role) {
        return users.save(new User(username, "synthetic-test-hash", role, UserStatus.APPROVED, null, false)).getId();
    }

    private long createCompetition(String name) {
        return competitions.create(headmaster, new CompetitionService.Details(name, LocalDate.of(2026, 12, 20))).id();
    }

    private long createPlannedActivity(long id) {
        return activities.create(headmaster, id, QUIZ, List.of(ids.get(GRYFFINDOR)), null).activity().id();
    }

    private void seed(long... values) {
        for (HouseCode house : HouseCode.values()) {
            long points = values[house.ordinal()];
            if (points != 0) {
                adjustment(professor, house, points, house.name());
            }
        }
    }

    private ScoringService.StandaloneResult adjustment(long actor, HouseCode house, long points, String requestId) {
        return adjustmentIn(competition, actor, house, points, requestId);
    }

    private ScoringService.StandaloneResult adjustmentIn(long id, long actor, HouseCode house, long points, String requestId) {
        return scoring.recordStandalone(actor, id, new ScoringService.StandaloneRequest(
                ids.get(house), points < 0 ? PENALTY : BONUS, points, "Test scoring", requestId));
    }

    private long count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE competition_id = ?", Long.class, competition);
    }
}
