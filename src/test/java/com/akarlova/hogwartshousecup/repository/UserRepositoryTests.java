package com.akarlova.hogwartshousecup.repository;

import com.akarlova.hogwartshousecup.entity.House;
import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.entity.UserRole;
import com.akarlova.hogwartshousecup.entity.UserStatus;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
@ActiveProfiles("test")
class UserRepositoryTests {

    private static final String TEST_HASH = "synthetic-test-hash";

    private final UserRepository users;
    private final HouseRepository houses;
    private final EntityManager entityManager;

    @Autowired
    UserRepositoryTests(UserRepository users, HouseRepository houses, EntityManager entityManager) {
        this.users = users;
        this.houses = houses;
        this.entityManager = entityManager;
    }

    @Test
    @Transactional
    void persistsUsersWithAndWithoutHouseAffiliation() {
        House house = houses.findByCode(HouseCode.RAVENCLAW).orElseThrow();
        User professor = users.save(new User("test-professor", TEST_HASH, UserRole.PROFESSOR,
                UserStatus.PENDING_APPROVAL, house, false));
        User headmaster = users.save(new User("test-headmaster", TEST_HASH, UserRole.HEADMASTER,
                UserStatus.APPROVED, null, true));
        users.flush();
        entityManager.clear();

        assertTrue(users.existsByUsername("test-professor"));
        assertFalse(users.existsByUsername("test-unknown"));
        User reloadedProfessor = users.findByUsername("test-professor").orElseThrow();
        assertEquals(professor.getId(), reloadedProfessor.getId());
        assertEquals(UserRole.PROFESSOR, reloadedProfessor.getRole());
        assertEquals(UserStatus.PENDING_APPROVAL, reloadedProfessor.getStatus());
        assertEquals(HouseCode.RAVENCLAW, reloadedProfessor.getHouse().getCode());
        assertNotNull(reloadedProfessor.getCreatedAt());
        assertFalse(reloadedProfessor.isMustChangePassword());

        User reloadedHeadmaster = users.findByUsername("test-headmaster").orElseThrow();
        assertEquals(headmaster.getId(), reloadedHeadmaster.getId());
        assertEquals(UserRole.HEADMASTER, reloadedHeadmaster.getRole());
        assertEquals(UserStatus.APPROVED, reloadedHeadmaster.getStatus());
        assertNull(reloadedHeadmaster.getHouse());
        assertTrue(reloadedHeadmaster.isMustChangePassword());
    }

    @Test
    @Transactional
    void rejectsDuplicateUsernames() {
        users.saveAndFlush(new User("test-duplicate", TEST_HASH, UserRole.PROFESSOR,
                UserStatus.PENDING_APPROVAL, null, false));

        User duplicate = new User("test-duplicate", TEST_HASH, UserRole.PROFESSOR,
                UserStatus.PENDING_APPROVAL, null, false);
        DataIntegrityViolationException exception = assertThrows(DataIntegrityViolationException.class,
                () -> users.saveAndFlush(duplicate));
        PSQLException cause = assertInstanceOf(PSQLException.class, exception.getMostSpecificCause());
        assertEquals("23505", cause.getSQLState());
        assertEquals("users_username_uk", cause.getServerErrorMessage().getConstraint());
    }
}
