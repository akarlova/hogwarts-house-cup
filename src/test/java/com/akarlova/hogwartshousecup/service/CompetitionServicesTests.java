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

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.FORBIDDEN;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.INVALID_INPUT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.NOT_FOUND;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class CompetitionServicesTests {

    private static final ActivityService.Details QUIZ = new ActivityService.Details("Quiz", null, 10);
    private static final LocalDate GAME_DATE = LocalDate.of(2026, 12, 20);

    private final CompetitionService competitions;
    private final ActivityService activities;
    private final CompetitionScores scores;
    private final UserRepository users;
    private final HouseRepository houses;
    private final JdbcTemplate jdbc;

    private long headmaster;
    private long professor;
    private long assignedProfessor;
    private long disabled;
    private long gryffindor;
    private long ravenclaw;
    private long slytherin;
    private long competition;

    @Autowired
    CompetitionServicesTests(CompetitionService competitions, ActivityService activities, CompetitionScores scores,
                             UserRepository users, HouseRepository houses, JdbcTemplate jdbc) {
        this.competitions = competitions;
        this.activities = activities;
        this.scores = scores;
        this.users = users;
        this.houses = houses;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void prepare() {
        House affiliation = houses.findByCode(HouseCode.SLYTHERIN).orElseThrow();
        slytherin = affiliation.getId();
        gryffindor = houses.findByCode(HouseCode.GRYFFINDOR).orElseThrow().getId();
        ravenclaw = houses.findByCode(HouseCode.RAVENCLAW).orElseThrow().getId();
        headmaster = user("head", UserRole.HEADMASTER, UserStatus.APPROVED, null);
        professor = user("prof", UserRole.PROFESSOR, UserStatus.APPROVED, affiliation);
        assignedProfessor = user("assigned", UserRole.PROFESSOR, UserStatus.APPROVED, null);
        disabled = user("disabled", UserRole.PROFESSOR, UserStatus.DISABLED, null);
        competition = competitions.create(headmaster, new CompetitionService.Details("Winter Cup", GAME_DATE)).id();
    }

    @Test
    void createsSettingsSupportsDraftCrudAndSortsACompetitionPage() {
        assertFalse(competitions.readSettings(headmaster, competition).soundEnabled());
        assertFalse(competitions.readSettings(headmaster, competition).ceremonyMusicEnabled());
        CompetitionService.Presentation settings = new CompetitionService.Presentation(true, true, "Red", null, null, null);
        assertEquals(settings, competitions.updateSettings(headmaster, competition, settings));
        assertEquals(settings, competitions.readSettings(headmaster, competition));
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> competitions.updateSettings(professor, competition, settings)).getKind());
        competitions.update(headmaster, competition, new CompetitionService.Details("A Winter Cup", GAME_DATE));
        assertEquals("A Winter Cup", competitions.read(professor, competition).name());
        long other = competitions.create(headmaster, new CompetitionService.Details("Z Winter Cup", GAME_DATE)).id();
        assertEquals(competition, competitions.list(professor, PageRequest.of(0, 1, Sort.by("name")))
                .getContent().getFirst().id());

        long planned = activities.create(headmaster, other, QUIZ, null, List.of(professor)).activity().id();
        competitions.delete(headmaster, other);
        assertEquals(NOT_FOUND, assertThrows(ServiceException.class,
                () -> activities.read(headmaster, other, planned)).getKind());
        assertEquals(NOT_FOUND, assertThrows(ServiceException.class,
                () -> competitions.read(headmaster, other)).getKind());
    }

    @Test
    void validatesReadinessAndRejectsASecondActiveCompetition() {
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> competitions.start(headmaster, competition)).getKind());
        long planned = activities.create(headmaster, competition, QUIZ, null, List.of(assignedProfessor)).activity().id();
        users.findById(assignedProfessor).orElseThrow().changeStatus(UserStatus.DISABLED);
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> competitions.start(headmaster, competition)).getKind());
        activities.assignProfessors(headmaster, competition, planned, List.of(professor));
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> competitions.start(professor, competition)).getKind());
        assertEquals(CompetitionStatus.IN_PROGRESS, competitions.start(headmaster, competition).status());

        long other = competitions.create(headmaster, new CompetitionService.Details("Second Cup", GAME_DATE)).id();
        activities.create(headmaster, other, QUIZ, null, null);
        assertEquals(CONFLICT, assertThrows(ServiceException.class, () -> competitions.start(headmaster, other)).getKind());
        assertEquals(CompetitionStatus.CREATED, competitions.read(professor, other).status());
    }

    @Test
    void validatesParticipantsAssignmentsAndDraftActivityEdits() {
        assertEquals(4, activities.create(headmaster, competition, QUIZ, null, null).houseIds().size());
        ActivityService.View subset = activities.create(headmaster, competition, QUIZ,
                List.of(gryffindor, ravenclaw), List.of(professor, assignedProfessor));
        long id = subset.activity().id();
        assertEquals(Set.of(gryffindor, ravenclaw), subset.houseIds());
        assertEquals(Set.of(professor, assignedProfessor), subset.professorIds());
        assertEquals(Set.of(gryffindor), activities.assignHouses(headmaster, competition, id, List.of(gryffindor)).houseIds());
        assertEquals("Relay", activities.update(headmaster, competition, id,
                new ActivityService.Details("Relay", "Rules", 7)).activity().name());
        for (List<Long> invalid : List.of(List.<Long>of(), List.of(gryffindor, gryffindor), List.of(-1L))) {
            assertEquals(INVALID_INPUT, assertThrows(ServiceException.class,
                    () -> activities.create(headmaster, competition, QUIZ, invalid, null)).getKind());
        }
        for (long invalid : List.of(headmaster, disabled, -1L)) {
            assertEquals(INVALID_INPUT, assertThrows(ServiceException.class,
                    () -> activities.assignProfessors(headmaster, competition, id, List.of(invalid))).getKind());
        }
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> activities.create(professor, competition, QUIZ, null, null)).getKind());
        assertThrows(ConstraintViolationException.class, () -> activities.create(headmaster, competition,
                new ActivityService.Details(" ", null, 0), null, null));
        activities.delete(headmaster, competition, id);
        assertEquals(1, activities.list(professor, competition).size());
    }

    @Test
    void scoresAsAnUnassignedProfessorAndKeepsZeroResultWithoutAnimation() {
        long activity = activities.create(headmaster, competition, QUIZ, List.of(gryffindor, ravenclaw),
                List.of(assignedProfessor)).activity().id();
        competitions.start(headmaster, competition);
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> activities.assignHouses(headmaster, competition, activity, List.of(gryffindor))).getKind());
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> activities.start(disabled, competition, activity)).getKind());
        activities.start(professor, competition, activity);
        activities.assignProfessors(headmaster, competition, activity, List.of(assignedProfessor, professor));
        activities.assignProfessors(headmaster, competition, activity, List.of(assignedProfessor));
        List<ActivityService.Result> valid = List.of(result(gryffindor, 0), result(ravenclaw, 8));
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> activities.submit(disabled, competition, activity, valid, null)).getKind());
        for (List<ActivityService.Result> invalid : List.of(List.of(result(gryffindor, 1)),
                List.of(result(gryffindor, 1), result(gryffindor, 2)),
                List.of(result(gryffindor, 1), result(slytherin, 2)),
                List.of(result(gryffindor, 1), result(ravenclaw, 11)),
                List.of(result(gryffindor, -1), result(ravenclaw, 8)))) {
            assertEquals(INVALID_INPUT, assertThrows(ServiceException.class,
                    () -> activities.submit(professor, competition, activity, invalid, null)).getKind());
        }
        assertEquals(0L, countScores(activity));
        assertEquals(2L, jdbc.queryForObject("SELECT count(*) FROM score_events WHERE competition_id = ?", Long.class, competition));
        assertEquals(ActivityStatus.COMPLETED, activities.submit(professor, competition, activity, valid, "Done").activity().status());
        assertEquals(2L, countScores(activity));
        assertEquals(List.of(0L, 8L), jdbc.queryForList(
                "SELECT delta_points FROM point_transactions WHERE activity_id = ? ORDER BY delta_points", Long.class, activity));
        assertEquals(List.of(professor, professor), jdbc.queryForList("""
                SELECT actor_id FROM point_operation_audit
                WHERE competition_id = ? AND action = 'ACTIVITY_SCORE_RECORDED' ORDER BY id
                """, Long.class, competition));
        assertEquals(List.of("COMPETITION_STARTED", "ACTIVITY_STARTED", "SCORE_CHANGED", "ACTIVITY_COMPLETED"),
                jdbc.queryForList("SELECT kind FROM score_events WHERE competition_id = ? ORDER BY sequence", String.class, competition));
        assertEquals(List.of(8L), jdbc.queryForList("""
                SELECT resulting_score FROM score_events WHERE competition_id = ? AND kind = 'SCORE_CHANGED'
                """, Long.class, competition));
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> activities.submit(professor, competition, activity, valid, null)).getKind());
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> activities.assignProfessors(headmaster, competition, activity, List.of(professor))).getKind());
    }

    @Test
    void createsAndScoresAnAssignedOrdinaryActivityAfterStart() {
        activities.create(headmaster, competition, QUIZ, null, null);
        competitions.start(headmaster, competition);
        var participants = List.of(gryffindor, ravenclaw);
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> activities.create(professor, competition, QUIZ, participants, null)).getKind());
        var created = activities.create(headmaster, competition, QUIZ, participants, List.of(assignedProfessor));
        long id = created.activity().id();
        assertEquals(Set.copyOf(participants), created.houseIds());
        assertEquals(Set.of(assignedProfessor), created.professorIds());
        assertEquals(1L, jdbc.queryForObject("""
                SELECT count(*) FROM point_operation_audit WHERE competition_id = ? AND action = 'ACTIVITY_CREATED'
                """, Long.class, competition));
        activities.start(assignedProfessor, competition, id);
        var result = activities.submit(assignedProfessor, competition, id,
                List.of(result(gryffindor, 4), result(ravenclaw, 8)), null);
        assertEquals(ActivityStatus.COMPLETED, result.activity().status());
        assertEquals(2L, countScores(id));
    }

    @Test
    void selectsActualTiedLeadersAndSupportsConsecutiveTieBreakers() {
        long ordinary = activities.create(headmaster, competition, QUIZ, List.of(gryffindor, ravenclaw), null).activity().id();
        competitions.start(headmaster, competition);
        activities.start(headmaster, competition, ordinary);
        activities.submit(headmaster, competition, ordinary, List.of(result(gryffindor, 5), result(ravenclaw, 5)), null);
        jdbc.update("""
                INSERT INTO point_transactions (competition_id, house_id, author_id, delta_points, type, comment, created_at)
                VALUES (?, ?, ?, -5, 'PENALTY', 'Test fixture', CURRENT_TIMESTAMP)
                """, competition, slytherin, professor);
        assertEquals(List.of(new CompetitionScores.HouseScore(HouseCode.GRYFFINDOR, 5),
                new CompetitionScores.HouseScore(HouseCode.SLYTHERIN, -5),
                new CompetitionScores.HouseScore(HouseCode.RAVENCLAW, 5),
                new CompetitionScores.HouseScore(HouseCode.HUFFLEPUFF, 0)), scores.read(professor, competition));
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> activities.createTieBreaker(disabled, competition, QUIZ, null)).getKind());
        ActivityService.View first = activities.createTieBreaker(professor, competition, QUIZ, null);
        assertTrue(first.activity().tieBreaker());
        assertEquals(Set.of(gryffindor, ravenclaw), first.houseIds());
        assertEquals(Set.of(professor), first.professorIds());
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> activities.createTieBreaker(headmaster, competition, QUIZ, null)).getKind());
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> activities.delete(professor, competition, first.activity().id())).getKind());
        activities.start(assignedProfessor, competition, first.activity().id());
        activities.submit(assignedProfessor, competition, first.activity().id(),
                List.of(result(gryffindor, 1), result(ravenclaw, 1)), null);
        assertEquals(List.of(5L, 5L, 6L, 6L), jdbc.queryForList("""
                SELECT resulting_score FROM score_events
                WHERE competition_id = ? AND kind = 'SCORE_CHANGED' ORDER BY sequence
                """, Long.class, competition));
        ActivityService.View second = activities.createTieBreaker(headmaster, competition, QUIZ, List.of(assignedProfessor));
        assertEquals(Set.of(assignedProfessor), second.professorIds());
        assertEquals(Set.of(gryffindor, ravenclaw), second.houseIds());
        activities.delete(headmaster, competition, second.activity().id());
        long decisive = activities.createTieBreaker(headmaster, competition, QUIZ, null).activity().id();
        activities.start(headmaster, competition, decisive);
        activities.submit(headmaster, competition, decisive, List.of(result(gryffindor, 1), result(ravenclaw, 0)), null);
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> activities.createTieBreaker(headmaster, competition, QUIZ, null)).getKind());
    }

    @Test
    void refusesToTruncateOutOfRangeAggregates() {
        jdbc.update("""
                INSERT INTO point_transactions (competition_id, house_id, author_id, delta_points, type, comment, created_at)
                VALUES (?, ?, ?, ?, 'BONUS', 'Test fixture', CURRENT_TIMESTAMP),
                       (?, ?, ?, 1, 'BONUS', 'Test fixture', CURRENT_TIMESTAMP)
                """, competition, gryffindor, headmaster, Long.MAX_VALUE, competition, gryffindor, headmaster);
        assertEquals(CONFLICT, assertThrows(ServiceException.class, () -> scores.read(headmaster, competition)).getKind());
    }

    private ActivityService.Result result(long house, int score) {
        return new ActivityService.Result(house, score);
    }

    private long countScores(long activityId) {
        return jdbc.queryForObject("SELECT count(*) FROM point_transactions WHERE activity_id = ?", Long.class, activityId);
    }

    private long user(String name, UserRole role, UserStatus status, House affiliation) {
        return users.save(new User("test-service-" + name, "synthetic-test-hash", role, status, affiliation, false)).getId();
    }
}
