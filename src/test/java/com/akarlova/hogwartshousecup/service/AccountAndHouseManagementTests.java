package com.akarlova.hogwartshousecup.service;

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

import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.FORBIDDEN;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.INVALID_INPUT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class AccountAndHouseManagementTests {

    private final UserRepository accounts;
    private final UserService users;
    private final HouseService houses;
    private final HouseRepository catalog;
    private final CompetitionService competitions;
    private final ActivityService activities;
    private final JdbcTemplate jdbc;

    private long headmaster;
    private long professor;
    private long gryffindor;

    @Autowired
    AccountAndHouseManagementTests(UserRepository accounts, UserService users, HouseService houses,
                                  HouseRepository catalog, CompetitionService competitions,
                                  ActivityService activities, JdbcTemplate jdbc) {
        this.accounts = accounts;
        this.users = users;
        this.houses = houses;
        this.catalog = catalog;
        this.competitions = competitions;
        this.activities = activities;
        this.jdbc = jdbc;
    }

    @BeforeEach
    void setup() {
        headmaster = accounts.save(new User("stage41-management-head", "synthetic-test-hash",
                UserRole.HEADMASTER, UserStatus.APPROVED, null, false)).getId();
        professor = accounts.save(new User("stage41-management-prof", "synthetic-test-hash",
                UserRole.PROFESSOR, UserStatus.APPROVED, null, false)).getId();
        gryffindor = catalog.findByCode(HouseCode.GRYFFINDOR).orElseThrow().getId();
    }

    @Test
    void validatesUserAdministrationAndPreservesHistoricallyReferencedAccounts() {
        long competition = draftWithActivity();
        jdbc.update("""
                INSERT INTO point_operation_audit (competition_id, actor_id, action, occurred_at, before_values)
                VALUES (?, ?, 'POINT_CANCELLED', CURRENT_TIMESTAMP, jsonb_build_object('authorId', CAST(? AS bigint)))
                """, competition, headmaster, professor);
        var updated = users.update(headmaster, professor, new UserService.ProfessorDetails("  Revised-Professor ", gryffindor));
        assertEquals("revised-professor", updated.username());
        assertEquals(HouseCode.GRYFFINDOR, updated.houseCode());
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class, () -> users.read(professor, headmaster)).getKind());
        assertEquals(INVALID_INPUT, assertThrows(ServiceException.class, () -> users.list(headmaster,
                PageRequest.of(0, 5, Sort.by("passwordHash")))).getKind());
        assertEquals(2, users.list(headmaster, PageRequest.of(0, 5, Sort.by("username"))).getTotalElements());
        assertEquals(UserService.Deletion.RETAINED_DISABLED, users.delete(headmaster, professor));
        assertEquals(UserStatus.DISABLED, users.read(headmaster, professor).status());
        assertEquals(1L, jdbc.queryForObject("SELECT count(*) FROM point_operation_audit WHERE competition_id = ?",
                Long.class, competition));
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class, () -> users.reject(headmaster, headmaster)).getKind());
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class, () -> users.disable(headmaster, headmaster)).getKind());
    }

    @Test
    void replacesMissingCanonicalHouseAndKeepsStartReadiness() {
        assertEquals(4, houses.list().size());
        var original = houses.read(gryffindor);
        assertEquals(HouseCode.GRYFFINDOR, original.code());
        var metadata = new HouseService.Metadata("Updated House", "Founder", "Motto", "Description",
                "#AA0000", "#00AA00", "/images/houses/banner.webp", null, null, "Gem");
        assertEquals(metadata, houses.update(headmaster, gryffindor, metadata).metadata());
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> houses.update(professor, gryffindor, metadata)).getKind());
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> houses.create(headmaster, HouseCode.GRYFFINDOR, metadata)).getKind());
        assertThrows(ConstraintViolationException.class, () -> houses.create(headmaster, null, metadata));
        long competition = draftWithActivity();
        houses.delete(headmaster, gryffindor);
        assertEquals(3, houses.list().size());
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> competitions.start(headmaster, competition)).getKind());
        var restored = houses.create(headmaster, HouseCode.GRYFFINDOR, original.metadata());
        assertEquals(4, houses.list().size());
        competitions.start(headmaster, competition);
        assertEquals(CONFLICT, assertThrows(ServiceException.class,
                () -> houses.delete(headmaster, restored.id())).getKind());
    }

    @Test
    void foreignKeyPreventsDeletionOfReferencedHouse() {
        users.update(headmaster, professor, new UserService.ProfessorDetails("stage41-management-prof", gryffindor));
        assertEquals(CONFLICT, assertThrows(ServiceException.class, () -> houses.delete(headmaster, gryffindor)).getKind());
    }

    private long draftWithActivity() {
        long competition = competitions.create(headmaster,
                new CompetitionService.Details("House management cup", LocalDate.of(2026, 12, 20))).id();
        long slytherin = catalog.findByCode(HouseCode.SLYTHERIN).orElseThrow().getId();
        activities.create(headmaster, competition, new ActivityService.Details("Quiz", null, 10),
                List.of(slytherin), null);
        return competition;
    }
}
