package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.Competition;
import com.akarlova.hogwartshousecup.entity.House;
import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.entity.PointTransactionType;
import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.entity.UserRole;
import com.akarlova.hogwartshousecup.entity.UserStatus;
import com.akarlova.hogwartshousecup.repository.CompetitionRepository;
import com.akarlova.hogwartshousecup.repository.HouseRepository;
import com.akarlova.hogwartshousecup.repository.UserRepository;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static com.akarlova.hogwartshousecup.entity.PointTransactionType.ACTIVITY_SCORE;
import static com.akarlova.hogwartshousecup.entity.PointTransactionType.BONUS;
import static com.akarlova.hogwartshousecup.entity.PointTransactionType.HEADMASTER_BONUS;
import static com.akarlova.hogwartshousecup.entity.PointTransactionType.PENALTY;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.FORBIDDEN;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.INVALID_INPUT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.NOT_FOUND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ScoringServiceTests {

    private final ScoringService scoring;
    private final CompetitionService competitions;
    private final ActivityService activities;
    private final CompetitionScores scores;
    private final CompetitionRepository competitionRepository;
    private final UserRepository users;
    private final HouseRepository houses;
    private final JdbcTemplate jdbc;

    private long competition;
    private long activity;
    private long target;
    private long otherHouse;
    private long headmaster;
    private long professor;

    @Autowired
    ScoringServiceTests(ScoringService scoring, CompetitionService competitions, ActivityService activities,
                        CompetitionScores scores, CompetitionRepository competitionRepository,
                        UserRepository users, HouseRepository houses, JdbcTemplate jdbc) {
        this.scoring = scoring;
        this.competitions = competitions;
        this.activities = activities;
        this.scores = scores;
        this.competitionRepository = competitionRepository;
        this.users = users;
        this.houses = houses;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void setUp() {
        House slytherin = houses.findByCode(HouseCode.SLYTHERIN).orElseThrow();
        otherHouse = slytherin.getId();
        target = houses.findByCode(HouseCode.GRYFFINDOR).orElseThrow().getId();
        headmaster = users.save(new User("test-scoring-head", "synthetic-test-hash", UserRole.HEADMASTER,
                UserStatus.APPROVED, null, false)).getId();
        professor = users.save(new User("test-scoring-prof", "synthetic-test-hash", UserRole.PROFESSOR,
                UserStatus.APPROVED, slytherin, false)).getId();
        competition = createCompetition("Scoring Cup");
        activity = activities.create(headmaster, competition, new ActivityService.Details("Quiz", null, 10),
                List.of(target), null).activity().id();
        competitions.start(headmaster, competition);
    }

    @Test
    void scoresAcrossHousesAndReturnsScopedReadOnlyHistories() {
        var bonus = record(professor, BONUS, 20, "Teamwork", "request-a");
        var penalty = record(professor, PENALTY, -30, "Late arrival", "request-b");
        assertEquals(20L, bonus.originallyAccepted().resultingScore());
        assertEquals(-10L, penalty.originallyAccepted().resultingScore());
        assertEquals(-10L, scores.read(professor, competition).getFirst().points());
        assertThrows(ConstraintViolationException.class, () -> record(professor, BONUS, 1, " ", "request-c"));
        assertThrows(ConstraintViolationException.class, () -> record(professor, BONUS, 1, "Reason", " "));
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> record(professor, HEADMASTER_BONUS, 5, "Final award", "request-d")).getKind());
        for (var request : List.of(new ScoringService.StandaloneRequest(target, BONUS, 0, "Zero", "bad-1"),
                new ScoringService.StandaloneRequest(target, PENALTY, 1, "Wrong sign", "bad-2"),
                new ScoringService.StandaloneRequest(target, BONUS, -1, "Wrong sign", "bad-3"),
                new ScoringService.StandaloneRequest(target, ACTIVITY_SCORE, 1, "Wrong type", "bad-4"))) {
            assertEquals(INVALID_INPUT, assertThrows(ServiceException.class,
                    () -> scoring.recordStandalone(professor, competition, request)).getKind());
        }
        assertEquals(NOT_FOUND, assertThrows(ServiceException.class, () -> scoring.recordStandalone(professor, competition,
                new ScoringService.StandaloneRequest(-1, BONUS, 1, "Reason", "unknown"))).getKind());
        record(headmaster, HEADMASTER_BONUS, 5, "Final award", "request-d");

        var page = scoring.history(professor, competition, PageRequest.of(0, 1, Sort.by("deltaPoints")));
        assertEquals(3, page.getTotalElements());
        assertEquals(PENALTY, page.getContent().getFirst().type());
        assertEquals("test-scoring-prof", page.getContent().getFirst().authorUsername());
        assertEquals(0, scoring.houseHistory(professor, competition, otherHouse, PageRequest.of(0, 10)).getTotalElements());
        assertEquals(3, scoring.houseHistory(professor, competition, target, PageRequest.of(0, 10)).getTotalElements());
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> scoring.auditHistory(professor, competition, PageRequest.of(0, 10))).getKind());
        var audit = scoring.auditHistory(headmaster, competition, PageRequest.of(0, 1, Sort.by("id")));
        assertEquals(4, audit.getTotalElements());
        assertEquals("COMPETITION_STARTED", audit.getContent().getFirst().action());
        assertEquals(List.of(20L, -30L, 5L), eventValues("delta_points"));
        assertEquals(List.of(20L, -10L, -5L), eventValues("resulting_score"));
    }

    @Test
    void replaysOriginalReceiptAfterCorrectionAndDeletionAndChecksTheEntirePayload() {
        var original = record(professor, BONUS, 50, "  Outstanding teamwork  ", " stable ");
        assertFalse(original.replayed());
        var replay = record(professor, BONUS, 50, "Outstanding teamwork", "stable");
        assertTrue(replay.replayed());
        assertEquals(original.originallyAccepted(), replay.originallyAccepted());
        for (var different : List.of(
                new ScoringService.StandaloneRequest(target, PENALTY, -50, "Outstanding teamwork", "stable"),
                new ScoringService.StandaloneRequest(otherHouse, BONUS, 50, "Outstanding teamwork", "stable"),
                new ScoringService.StandaloneRequest(target, BONUS, 51, "Outstanding teamwork", "stable"),
                new ScoringService.StandaloneRequest(target, BONUS, 50, "Other reason", "stable"))) {
            assertEquals(CONFLICT, assertThrows(ServiceException.class,
                    () -> scoring.recordStandalone(professor, competition, different)).getKind());
        }
        var headmasterSameId = record(headmaster, BONUS, 1, "Different actor", "stable");
        assertFalse(headmasterSameId.replayed());
        long id = original.originallyAccepted().operationId();
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> scoring.correct(professor, competition, id, 30, "Unauthorized")).getKind());
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> scoring.cancel(professor, competition, id, "Unauthorized")).getKind());
        assertEquals(INVALID_INPUT, assertThrows(ServiceException.class,
                () -> scoring.correct(headmaster, competition, id, -1, "Wrong sign")).getKind());
        var corrected = scoring.correct(headmaster, competition, id, 30, "Verified award");
        assertEquals("Outstanding teamwork", corrected.comment());
        assertEquals(professor, corrected.authorId());
        assertEquals(headmaster, corrected.updatedById());
        assertNotNull(corrected.updatedAt());
        assertEquals(original.originallyAccepted(), record(professor, BONUS, 50, "Outstanding teamwork", "stable").originallyAccepted());
        scoring.correct(headmaster, competition, id, 30, "Confirmed");
        scoring.cancel(headmaster, competition, id, "Duplicate award");
        assertEquals(original.originallyAccepted(), record(professor, BONUS, 50, "Outstanding teamwork", "stable").originallyAccepted());
        assertEquals(1, scoring.history(headmaster, competition, PageRequest.of(0, 10)).getTotalElements());
        assertEquals(List.of(50L, 1L, -20L, -30L), eventValues("delta_points"));
        assertEquals(List.of(50L, 51L, 31L, 1L), eventValues("resulting_score"));
        var audit = scoring.auditHistory(headmaster, competition, PageRequest.of(0, 10)).getContent();
        assertEquals(2L, audit.stream().filter(row -> "stable".equals(row.requestId())).count());
        var cancellation = audit.stream().filter(row -> row.action().equals("POINT_CANCELLED")).findFirst().orElseThrow();
        assertEquals(30, cancellation.beforeValues().get("deltaPoints").asInt());
        assertEquals(professor, cancellation.beforeValues().get("authorId").asLong());
        assertEquals("Duplicate award", cancellation.reason());
    }

    @Test
    void correctsPenaltiesAndCancelsThemWithTheOppositeSignedEvent() {
        long id = record(professor, PENALTY, -15, "Late", "late").originallyAccepted().operationId();
        assertEquals(INVALID_INPUT, assertThrows(ServiceException.class,
                () -> scoring.correct(headmaster, competition, id, 0, "Wrong sign")).getKind());
        scoring.correct(headmaster, competition, id, -10, "Reduced penalty");
        scoring.correct(headmaster, competition, id, -20, "Increased penalty");
        scoring.cancel(headmaster, competition, id, "Mistake");
        assertEquals(List.of(-15L, 5L, -10L, 20L), eventValues("delta_points"));
        assertEquals(List.of(-15L, -10L, -20L, 0L), eventValues("resulting_score"));
    }

    @Test
    void correctsAndCancelsCompletedActivityScoreWithoutReplacingItsRow() {
        activities.start(professor, competition, activity);
        activities.submit(professor, competition, activity, List.of(new ActivityService.Result(target, 4)), "Quiz comment");
        var point = scoring.history(headmaster, competition, PageRequest.of(0, 10)).getContent().getFirst();
        assertEquals(INVALID_INPUT, assertThrows(ServiceException.class,
                () -> scoring.correct(headmaster, competition, point.id(), 11, "Exceeds limit")).getKind());
        assertEquals(INVALID_INPUT, assertThrows(ServiceException.class,
                () -> scoring.correct(headmaster, competition, point.id(), -1, "Invalid score")).getKind());
        var corrected = scoring.correct(headmaster, competition, point.id(), 8, "Recount");
        assertEquals(8, corrected.deltaPoints());
        assertEquals(point.createdAt(), corrected.createdAt());
        assertEquals("Quiz comment", corrected.comment());
        scoring.cancel(headmaster, competition, point.id(), "Invalid answer");
        var preserved = scoring.history(professor, competition, PageRequest.of(0, 10)).getContent().getFirst();
        assertEquals(point.id(), preserved.id());
        assertEquals(point.authorId(), preserved.authorId());
        assertEquals(point.activityId(), preserved.activityId());
        assertEquals(headmaster, preserved.updatedById());
        assertEquals(0, preserved.deltaPoints());
        assertEquals("COMPLETED", activities.read(professor, competition, activity).activity().status().name());
        assertEquals(List.of(4L, 4L, -8L), eventValues("delta_points"));
        assertEquals(List.of(4L, 8L, 0L), eventValues("resulting_score"));
    }

    @Test
    void checksAuthorizationBeforeReplayAndLifecycleOnlyForNewWrites() {
        var accepted = record(professor, BONUS, 10, "Bonus", "lifecycle");
        long draft = createCompetition("Draft Cup");
        var request = new ScoringService.StandaloneRequest(target, BONUS, 10, "Bonus", "lifecycle");
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> scoring.recordStandalone(professor, draft, request)).getKind());
        Competition entity = competitionRepository.findById(competition).orElseThrow();
        entity.finishScoring();
        assertEquals(accepted.originallyAccepted(), record(professor, BONUS, 10, "Bonus", "lifecycle").originallyAccepted());
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> record(professor, BONUS, 10, "Bonus", "new-request")).getKind());
        record(headmaster, HEADMASTER_BONUS, 5, "Final award", "final");
        scoring.correct(headmaster, competition, accepted.originallyAccepted().operationId(), 9, "Recount");
        entity.markFinished(Instant.now(), users.findById(headmaster).orElseThrow(), 1);
        assertTrue(record(professor, BONUS, 10, "Bonus", "lifecycle").replayed());
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> scoring.cancel(headmaster, competition, accepted.originallyAccepted().operationId(), "Too late")).getKind());
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> record(headmaster, HEADMASTER_BONUS, 5, "Another award", "too-late")).getKind());
        User actor = users.findById(professor).orElseThrow();
        for (UserStatus inactive : List.of(UserStatus.DISABLED, UserStatus.REJECTED, UserStatus.PENDING_APPROVAL)) {
            actor.changeStatus(inactive);
            assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                    () -> record(professor, BONUS, 10, "Bonus", "lifecycle")).getKind());
        }
    }

    @Test
    void rejectsAggregateAndEventDeltaOverflow() {
        record(professor, BONUS, Long.MAX_VALUE, "Upper bound", "maximum");
        long minimum = scoring.recordStandalone(professor, competition,
                new ScoringService.StandaloneRequest(otherHouse, PENALTY, Long.MIN_VALUE, "Lower bound", "minimum"))
                .originallyAccepted().operationId();
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> scoring.cancel(headmaster, competition, minimum, "Unrepresentable event delta")).getKind());
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> record(professor, BONUS, 1, "Overflow", "overflow")).getKind());
    }

    private long createCompetition(String name) {
        return competitions.create(headmaster, new CompetitionService.Details(name, LocalDate.of(2026, 12, 20))).id();
    }

    private ScoringService.StandaloneResult record(long actor, PointTransactionType type, long value, String reason, String key) {
        return scoring.recordStandalone(actor, competition, new ScoringService.StandaloneRequest(target, type, value, reason, key));
    }

    private List<Long> eventValues(String column) {
        return jdbc.queryForList("""
                SELECT %s FROM score_events WHERE competition_id = ? AND kind = 'SCORE_CHANGED'
                ORDER BY sequence
                """.formatted(column), Long.class, competition);
    }
}
