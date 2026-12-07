package com.akarlova.hogwartshousecup.repository;

import com.akarlova.hogwartshousecup.entity.Competition;
import com.akarlova.hogwartshousecup.entity.CompetitionSettings;
import com.akarlova.hogwartshousecup.entity.CompetitionStatus;
import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.entity.UserRole;
import com.akarlova.hogwartshousecup.entity.UserStatus;
import jakarta.persistence.EntityManager;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class CompetitionRepositoryTests {

    private static final LocalDate GAME_DATE = LocalDate.of(2026, 12, 20);
    private static final Instant STARTED_AT = Instant.parse("2026-12-20T17:00:00Z");
    private static final Instant FINISHED_AT = Instant.parse("2026-12-20T19:00:00Z");

    private final CompetitionRepository competitions;
    private final CompetitionSettingsRepository settings;
    private final UserRepository users;
    private final EntityManager entityManager;
    private final JdbcTemplate jdbcTemplate;

    private User creator;

    @Autowired
    CompetitionRepositoryTests(CompetitionRepository competitions, CompetitionSettingsRepository settings,
                               UserRepository users, EntityManager entityManager, JdbcTemplate jdbcTemplate) {
        this.competitions = competitions;
        this.settings = settings;
        this.users = users;
        this.entityManager = entityManager;
        this.jdbcTemplate = jdbcTemplate;
    }

    @BeforeEach
    void createUser() {
        creator = users.save(new User("test-competition-headmaster", "synthetic-test-hash",
                UserRole.HEADMASTER, UserStatus.APPROVED, null, false));
    }

    @Test
    void persistsMultipleDraftsAndFinishedCompetitions() {
        Competition draft = competitions.save(new Competition("Draft A", GAME_DATE, creator));
        Competition otherDraft = competitions.save(new Competition("Draft B", GAME_DATE, creator));
        Competition finished = new Competition("Finished A", GAME_DATE, creator);
        Competition otherFinished = new Competition("Finished B", GAME_DATE, creator);
        for (Competition competition : new Competition[]{finished, otherFinished}) {
            competition.start(STARTED_AT);
            competition.finishScoring();
            competition.markFinished(FINISHED_AT, creator, 1);
            competitions.save(competition);
        }
        competitions.flush();
        entityManager.clear();

        Competition reloadedDraft = competitions.findById(draft.getId()).orElseThrow();
        assertEquals("Draft A", reloadedDraft.getName());
        assertEquals(GAME_DATE, reloadedDraft.getGameDate());
        assertEquals(CompetitionStatus.CREATED, reloadedDraft.getStatus());
        assertEquals(creator.getId(), reloadedDraft.getCreatedBy().getId());
        assertNull(reloadedDraft.getStartedAt());
        assertNull(reloadedDraft.getFinishedAt());
        assertNull(reloadedDraft.getFinishedBy());
        assertEquals(0L, reloadedDraft.getEventSequence());
        assertNull(reloadedDraft.getLatestPublishedRevision());
        assertEquals(CompetitionStatus.CREATED, competitions.findById(otherDraft.getId()).orElseThrow().getStatus());

        Competition reloadedFinished = competitions.findById(finished.getId()).orElseThrow();
        assertEquals(CompetitionStatus.FINISHED, reloadedFinished.getStatus());
        assertEquals(STARTED_AT, reloadedFinished.getStartedAt());
        assertEquals(FINISHED_AT, reloadedFinished.getFinishedAt());
        assertEquals(creator.getId(), reloadedFinished.getFinishedBy().getId());
        assertEquals(1L, reloadedFinished.getLatestPublishedRevision());
        assertEquals(CompetitionStatus.FINISHED, competitions.findById(otherFinished.getId()).orElseThrow().getStatus());

        reloadedFinished.reopenForCorrection();
        competitions.flush();
        entityManager.clear();

        Competition reopened = competitions.findById(finished.getId()).orElseThrow();
        assertEquals(CompetitionStatus.FINALIZING, reopened.getStatus());
        assertEquals(1L, reopened.getLatestPublishedRevision());
        assertEquals(FINISHED_AT, reopened.getFinishedAt());
        assertEquals(creator.getId(), reopened.getFinishedBy().getId());
    }

    @Test
    void persistsAndUpdatesSettingsWithCompetitionIdAsPrimaryKey() {
        Competition competition = competitions.save(new Competition("Settings", GAME_DATE, creator));
        CompetitionSettings initial = settings.saveAndFlush(new CompetitionSettings(competition));
        assertEquals(competition.getId(), initial.getId());
        entityManager.clear();

        CompetitionSettings reloaded = settings.findById(competition.getId()).orElseThrow();
        assertEquals(competition.getId(), reloaded.getCompetition().getId());
        assertFalse(reloaded.isSoundEnabled());
        assertFalse(reloaded.isCeremonyMusicEnabled());
        assertNull(reloaded.getGryffindorTeamLabel());
        reloaded.updatePresentation(true, true, "Team G", "Team S", "Team R", "Team H");
        settings.flush();
        entityManager.clear();

        CompetitionSettings updated = settings.findById(competition.getId()).orElseThrow();
        assertTrue(updated.isSoundEnabled());
        assertTrue(updated.isCeremonyMusicEnabled());
        assertEquals("Team G", updated.getGryffindorTeamLabel());
        assertEquals("Team S", updated.getSlytherinTeamLabel());
        assertEquals("Team R", updated.getRavenclawTeamLabel());
        assertEquals("Team H", updated.getHufflepuffTeamLabel());
    }

    @Test
    void rejectsSecondActiveCompetitionAcrossActiveStatuses() {
        Competition finalizing = new Competition("Finalizing", GAME_DATE, creator);
        finalizing.start(STARTED_AT);
        finalizing.finishScoring();
        competitions.saveAndFlush(finalizing);

        Competition draft = competitions.saveAndFlush(new Competition("Draft", GAME_DATE, creator));
        assertConstraint("23505", "competitions_single_active_uk",
                assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
                        "UPDATE competitions SET status = 'IN_PROGRESS' WHERE id = ?", draft.getId())));
    }

    @Test
    void rejectsSecondSettingsRecordForSameCompetition() {
        Competition competition = competitions.save(new Competition("Settings", GAME_DATE, creator));
        settings.saveAndFlush(new CompetitionSettings(competition));

        assertConstraint("23505", "competition_settings_pk",
                assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
                        "INSERT INTO competition_settings (competition_id) VALUES (?)", competition.getId())));
    }

    @Test
    void rejectsSettingsWithoutExistingCompetition() {
        assertConstraint("23503", "competition_settings_competition_fk",
                assertThrows(DataIntegrityViolationException.class, () -> jdbcTemplate.update(
                        "INSERT INTO competition_settings (competition_id) VALUES (?)", -1L)));
    }

    private void assertConstraint(String sqlState, String constraint, DataIntegrityViolationException exception) {
        PSQLException cause = assertInstanceOf(PSQLException.class, exception.getMostSpecificCause());
        assertEquals(sqlState, cause.getSQLState());
        assertEquals(constraint, cause.getServerErrorMessage().getConstraint());
    }
}
