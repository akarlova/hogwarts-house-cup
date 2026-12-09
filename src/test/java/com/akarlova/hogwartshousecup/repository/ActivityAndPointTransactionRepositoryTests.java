package com.akarlova.hogwartshousecup.repository;

import com.akarlova.hogwartshousecup.entity.Activity;
import com.akarlova.hogwartshousecup.entity.ActivityStatus;
import com.akarlova.hogwartshousecup.entity.Competition;
import com.akarlova.hogwartshousecup.entity.House;
import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.entity.PointTransaction;
import com.akarlova.hogwartshousecup.entity.PointTransactionType;
import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.entity.UserRole;
import com.akarlova.hogwartshousecup.entity.UserStatus;
import com.akarlova.hogwartshousecup.service.ScoringService;
import jakarta.persistence.EntityManager;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ActivityAndPointTransactionRepositoryTests {

    private static final LocalDate GAME_DATE = LocalDate.of(2026, 12, 20);
    private static final String TEST_HASH = "synthetic-test-hash";
    private static final String INSERT_SCORE = """
            INSERT INTO point_transactions (
                competition_id, activity_id, house_id, author_id, delta_points, type, created_at
            ) VALUES (?, ?, ?, ?, 0, 'ACTIVITY_SCORE', CURRENT_TIMESTAMP)
            """;

    private final ActivityRepository activities;
    private final PointTransactionRepository points;
    private final CompetitionRepository competitions;
    private final HouseRepository houses;
    private final UserRepository users;
    private final EntityManager entityManager;
    private final JdbcTemplate jdbcTemplate;

    private User headmaster;
    private User professor;
    private Competition competition;
    private House gryffindor;

    @Autowired
    ActivityAndPointTransactionRepositoryTests(ActivityRepository activities, PointTransactionRepository points,
                                               CompetitionRepository competitions, HouseRepository houses,
                                               UserRepository users, EntityManager entityManager,
                                               JdbcTemplate jdbcTemplate) {
        this.activities = activities;
        this.points = points;
        this.competitions = competitions;
        this.houses = houses;
        this.users = users;
        this.entityManager = entityManager;
        this.jdbcTemplate = jdbcTemplate;
    }

    @BeforeEach
    void createCompetition() {
        headmaster = users.save(new User("test-activity-headmaster", TEST_HASH, UserRole.HEADMASTER,
                UserStatus.APPROVED, null, false));
        professor = users.save(new User("test-activity-professor", TEST_HASH, UserRole.PROFESSOR,
                UserStatus.APPROVED, null, false));
        competition = competitions.save(new Competition("Test competition", GAME_DATE, headmaster));
        gryffindor = houses.findByCode(HouseCode.GRYFFINDOR).orElseThrow();
    }

    @Test
    void scoringHistoryUsesConstantStatementCountAcrossPageSizes(@Autowired ScoringService scoring) {
        for (int index = 1; index <= 13; index++) {
            var author = users.save(new User("test-history-author-" + index, TEST_HASH, UserRole.PROFESSOR,
                    UserStatus.APPROVED, null, false));
            var activity = activities.save(new Activity(competition, "History quiz " + index, null, 20,
                    Set.of(gryffindor), Set.of(author)));
            points.save(new PointTransaction(competition, activity, gryffindor, author, index,
                    PointTransactionType.ACTIVITY_SCORE, null));
        }
        entityManager.flush();

        var statistics = entityManager.getEntityManagerFactory().unwrap(SessionFactory.class).getStatistics();
        boolean wasEnabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            for (int size : new int[]{2, 12}) {
                entityManager.clear();
                long before = statistics.getPrepareStatementCount();
                var page = scoring.history(headmaster.getId(), competition.getId(), PageRequest.of(0, size, Sort.by("id")));
                long statements = statistics.getPrepareStatementCount() - before;
                assertEquals(13, page.getTotalElements());
                assertEquals(size, page.getNumberOfElements());
                for (int index = 0; index < size; index++) {
                    var point = page.getContent().get(index);
                    assertEquals("History quiz " + (index + 1), point.activityName());
                    assertEquals("test-history-author-" + (index + 1), point.authorUsername());
                    assertEquals(HouseCode.GRYFFINDOR, point.houseCode());
                }
                System.out.printf("Scoring history: %d of %d rows, %d prepared SQL statements%n",
                        page.getNumberOfElements(), page.getTotalElements(), statements);
                assertEquals(4, statements);
            }
        } finally {
            statistics.setStatisticsEnabled(wasEnabled);
        }
    }

    @Test
    void persistsActivityRelationshipsAndUpdatesJoinRowsOnly() {
        House ravenclaw = houses.findByCode(HouseCode.RAVENCLAW).orElseThrow();
        User secondProfessor = users.save(new User("test-second-professor", TEST_HASH, UserRole.PROFESSOR,
                UserStatus.APPROVED, null, false));
        Activity subset = activities.save(new Activity(competition, "Quiz", "Quiz rules", 30,
                Set.of(gryffindor, ravenclaw), Set.of(professor, secondProfessor)));
        Activity other = activities.saveAndFlush(new Activity(competition, "Relay", null, 20,
                Set.of(gryffindor), Set.of(professor)));
        entityManager.clear();

        Competition reloadedCompetition = competitions.findById(competition.getId()).orElseThrow();
        assertEquals(Set.of(subset.getId(), other.getId()), reloadedCompetition.getActivities().stream()
                .map(Activity::getId).collect(Collectors.toSet()));
        Activity reloaded = activities.findById(subset.getId()).orElseThrow();
        assertEquals(competition.getId(), reloaded.getCompetition().getId());
        assertEquals(ActivityStatus.PENDING, reloaded.getStatus());
        assertEquals("Quiz", reloaded.getName());
        assertEquals("Quiz rules", reloaded.getDescription());
        assertEquals(30, reloaded.getMaxPointsPerHouse());
        assertEquals(Set.of(HouseCode.GRYFFINDOR, HouseCode.RAVENCLAW), reloaded.getHouses().stream()
                .map(House::getCode).collect(Collectors.toSet()));
        assertEquals(Set.of(professor.getId(), secondProfessor.getId()), reloaded.getProfessors().stream()
                .map(User::getId).collect(Collectors.toSet()));

        reloaded.replaceParticipatingHouses(Set.of(houses.findById(gryffindor.getId()).orElseThrow()));
        reloaded.replaceAssignedProfessors(Set.of(users.findById(professor.getId()).orElseThrow()));
        activities.flush();
        entityManager.clear();

        Activity updated = activities.findById(subset.getId()).orElseThrow();
        assertEquals(Set.of(gryffindor.getId()), updated.getHouses().stream().map(House::getId).collect(Collectors.toSet()));
        assertEquals(Set.of(professor.getId()), updated.getProfessors().stream().map(User::getId).collect(Collectors.toSet()));
        Activity unchanged = activities.findById(other.getId()).orElseThrow();
        assertEquals(Set.of(professor.getId()), unchanged.getProfessors().stream().map(User::getId).collect(Collectors.toSet()));
        assertTrue(houses.existsById(ravenclaw.getId()));
        assertTrue(users.existsById(secondProfessor.getId()));
    }

    @Test
    void persistsZeroScoresBonusesAndPenalties() {
        Activity activity = activities.save(new Activity(competition, "Quiz", null, 30,
                Set.of(gryffindor), Set.of(professor)));
        activity.start();
        PointTransaction score = points.save(new PointTransaction(competition, activity, gryffindor, professor,
                0, PointTransactionType.ACTIVITY_SCORE, null));
        PointTransaction bonus = points.save(new PointTransaction(competition, null, gryffindor, professor,
                5, PointTransactionType.BONUS, "Teamwork"));
        PointTransaction penalty = points.save(new PointTransaction(competition, null, gryffindor, professor,
                -10, PointTransactionType.PENALTY, "Late submission"));
        PointTransaction finalBonus = points.save(new PointTransaction(competition, null, gryffindor, headmaster,
                3, PointTransactionType.HEADMASTER_BONUS, "Equalization"));
        activity.complete();
        points.flush();
        entityManager.clear();

        PointTransaction reloaded = points.findById(score.getId()).orElseThrow();
        assertEquals(0L, reloaded.getDeltaPoints());
        assertEquals(PointTransactionType.ACTIVITY_SCORE, reloaded.getType());
        assertEquals(competition.getId(), reloaded.getCompetition().getId());
        assertEquals(gryffindor.getId(), reloaded.getHouse().getId());
        assertEquals(professor.getId(), reloaded.getUser().getId());
        assertEquals(activity.getId(), reloaded.getActivity().getId());
        assertEquals(ActivityStatus.COMPLETED, reloaded.getActivity().getStatus());
        assertNull(reloaded.getComment());
        assertNotNull(reloaded.getCreatedAt());
        assertNull(reloaded.getUpdatedAt());
        assertNull(reloaded.getUpdatedBy());

        PointTransaction reloadedBonus = points.findById(bonus.getId()).orElseThrow();
        assertEquals(5L, reloadedBonus.getDeltaPoints());
        assertEquals(PointTransactionType.BONUS, reloadedBonus.getType());
        assertNull(reloadedBonus.getActivity());
        PointTransaction reloadedPenalty = points.findById(penalty.getId()).orElseThrow();
        assertEquals(-10L, reloadedPenalty.getDeltaPoints());
        assertEquals(PointTransactionType.PENALTY, reloadedPenalty.getType());
        assertEquals("Late submission", reloadedPenalty.getComment());
        assertEquals(PointTransactionType.HEADMASTER_BONUS, points.findById(finalBonus.getId()).orElseThrow().getType());
    }

    @Test
    void rejectsDuplicateActivityScoreEvenWhenZero() {
        Activity activity = activities.save(new Activity(competition, "Quiz", null, 30,
                Set.of(gryffindor), Set.of(professor)));
        points.saveAndFlush(new PointTransaction(competition, activity, gryffindor, professor,
                0, PointTransactionType.ACTIVITY_SCORE, null));

        DataIntegrityViolationException exception = assertThrows(DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(INSERT_SCORE, competition.getId(), activity.getId(), gryffindor.getId(),
                        professor.getId()));
        PSQLException cause = assertInstanceOf(PSQLException.class, exception.getMostSpecificCause());
        assertEquals("23505", cause.getSQLState());
        assertEquals("point_transactions_activity_score_uk", cause.getServerErrorMessage().getConstraint());
    }

    @Test
    void rejectsActivityFromAnotherCompetition() {
        Activity activity = activities.saveAndFlush(new Activity(competition, "Quiz", null, 30,
                Set.of(gryffindor), Set.of(professor)));
        Competition other = competitions.saveAndFlush(new Competition("Other competition", GAME_DATE, headmaster));

        DataIntegrityViolationException exception = assertThrows(DataIntegrityViolationException.class,
                () -> jdbcTemplate.update(INSERT_SCORE, other.getId(), activity.getId(), gryffindor.getId(),
                        professor.getId()));
        PSQLException cause = assertInstanceOf(PSQLException.class, exception.getMostSpecificCause());
        assertEquals("23503", cause.getSQLState());
        assertEquals("point_transactions_activity_competition_fk", cause.getServerErrorMessage().getConstraint());
    }
}
