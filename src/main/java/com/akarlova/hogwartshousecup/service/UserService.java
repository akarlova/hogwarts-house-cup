package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.House;
import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.entity.UserRole;
import com.akarlova.hogwartshousecup.entity.UserStatus;
import com.akarlova.hogwartshousecup.repository.HouseRepository;
import com.akarlova.hogwartshousecup.repository.UserRepository;
import com.akarlova.hogwartshousecup.security.AccountCredentials;
import com.akarlova.hogwartshousecup.security.AccountSessions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static com.akarlova.hogwartshousecup.entity.UserRole.HEADMASTER;
import static com.akarlova.hogwartshousecup.entity.UserRole.PROFESSOR;
import static com.akarlova.hogwartshousecup.entity.UserStatus.APPROVED;
import static com.akarlova.hogwartshousecup.entity.UserStatus.DISABLED;
import static com.akarlova.hogwartshousecup.entity.UserStatus.PENDING_APPROVAL;
import static com.akarlova.hogwartshousecup.entity.UserStatus.REJECTED;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.FORBIDDEN;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.INVALID_INPUT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.NOT_FOUND;

@Service
@Validated
@Transactional(readOnly = true)
public class UserService {

    public record Registration(@NotBlank String username, @NotBlank String password,
                               @NotBlank String passwordConfirmation, @Positive Long houseId) {
        @Override
        public String toString() {
            return "Registration[redacted]";
        }
    }

    public record PasswordChange(@NotBlank String currentPassword, @NotBlank String newPassword,
                                 @NotBlank String passwordConfirmation) {
        @Override
        public String toString() {
            return "PasswordChange[redacted]";
        }
    }

    public record ProfessorDetails(@NotBlank String username, @Positive Long houseId) {
    }

    public record Account(long id, String username, UserRole role, UserStatus status, Long houseId,
                          HouseCode houseCode, Instant createdAt, boolean mustChangePassword) {
    }

    public enum Deletion {
        DELETED,
        RETAINED_DISABLED
    }

    private static final Set<String> SORT_FIELDS = Set.of("id", "username", "role", "status", "createdAt");

    private final UserRepository users;
    private final HouseRepository houses;
    private final PasswordEncoder passwords;
    private final AccountSessions sessions;
    private final CompetitionAccess access;
    private final JdbcTemplate jdbc;

    UserService(UserRepository users, HouseRepository houses, PasswordEncoder passwords, AccountSessions sessions,
                CompetitionAccess access, JdbcTemplate jdbc) {
        this.users = users;
        this.houses = houses;
        this.passwords = passwords;
        this.sessions = sessions;
        this.access = access;
        this.jdbc = jdbc;
    }

    @Transactional
    public Account register(@NotNull @Valid Registration input) {
        return createProfessor(input);
    }

    @Transactional
    public Account create(long actorId, @NotNull @Valid Registration input) {
        access.headmaster(actorId);
        return createProfessor(input);
    }

    @Transactional
    public void initializeHeadmaster(String username, String password, boolean required) {
        jdbc.execute("LOCK TABLE users IN SHARE ROW EXCLUSIVE MODE");
        long existing = users.countByRole(HEADMASTER);
        if (existing > 1) {
            throw new IllegalStateException("More than one headmaster account exists");
        }
        if (existing == 1) {
            return;
        }
        if (password.isBlank()) {
            if (required) {
                throw new IllegalStateException("HEADMASTER_PASSWORD is required to initialize the headmaster account");
            }
            return;
        }
        try {
            String normalized = AccountCredentials.validateUsername(username);
            AccountCredentials.validatePassword(password, password);
            requireAvailableUsername(normalized, null);
            users.saveAndFlush(new User(normalized, passwords.encode(password), HEADMASTER, APPROVED, null, true));
        } catch (ServiceException exception) {
            throw new IllegalStateException("Invalid headmaster bootstrap configuration: " + exception.getMessage());
        }
    }

    public Account current(long actorId) {
        return view(access.approved(actorId));
    }

    @Transactional
    public void changePassword(long actorId, @NotNull @Valid PasswordChange input) {
        lockUser(actorId);
        User user = access.approved(actorId);
        AccountCredentials.validatePassword(input.newPassword(), input.passwordConfirmation());
        if (!passwords.matches(input.currentPassword(), user.getPasswordHash())) {
            throw new ServiceException(FORBIDDEN, "Current password is incorrect");
        }
        if (input.currentPassword().equals(input.newPassword())) {
            throw new ServiceException(INVALID_INPUT, "Choose a different password");
        }
        user.changePasswordHash(passwords.encode(input.newPassword()));
        sessions.revokeAfterCommit(user.getUsername());
    }

    public Page<Account> list(long actorId, Pageable pageable) {
        access.headmaster(actorId);
        if (pageable.isUnpaged() || pageable.getSort().stream().anyMatch(order -> !SORT_FIELDS.contains(order.getProperty()))) {
            throw new ServiceException(INVALID_INPUT, "User history requires pagination and supported sort fields");
        }
        return users.findAll(pageable).map(UserService::view);
    }

    public List<Account> approvedProfessors(long actorId) {
        access.headmaster(actorId);
        return users.findAllByRoleAndStatusOrderByUsername(PROFESSOR, APPROVED).stream()
                .map(UserService::view).toList();
    }

    public Account read(long actorId, long userId) {
        access.headmaster(actorId);
        return view(findUser(userId));
    }

    @Transactional
    public Account update(long actorId, long userId, @NotNull @Valid ProfessorDetails input) {
        User user = managedProfessor(actorId, userId);
        String username = AccountCredentials.validateUsername(input.username());
        requireAvailableUsername(username, userId);
        House house = house(input.houseId());
        if (!username.equals(user.getUsername())) {
            sessions.revokeAfterCommit(user.getUsername());
            user.changeUsername(username);
        }
        user.assignHouse(house);
        save(user);
        return view(user);
    }

    @Transactional
    public Account approve(long actorId, long userId) {
        return transition(managedProfessor(actorId, userId), PENDING_APPROVAL, APPROVED);
    }

    @Transactional
    public Account reject(long actorId, long userId) {
        return transition(managedProfessor(actorId, userId), PENDING_APPROVAL, REJECTED);
    }

    @Transactional
    public Account disable(long actorId, long userId) {
        return transition(managedProfessor(actorId, userId), APPROVED, DISABLED);
    }

    @Transactional
    public Deletion delete(long actorId, long userId) {
        User user = managedProfessor(actorId, userId);
        users.flush();
        sessions.revokeAfterCommit(user.getUsername());
        boolean referenced = Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM competitions WHERE created_by = ? OR finished_by = ?)
                    OR EXISTS (SELECT 1 FROM activity_professors WHERE user_id = ?)
                    OR EXISTS (SELECT 1 FROM point_transactions WHERE author_id = ? OR updated_by = ?)
                    OR EXISTS (SELECT 1 FROM competition_result_revisions WHERE published_by = ?)
                    OR EXISTS (SELECT 1 FROM point_operation_audit
                        WHERE actor_id = ?
                           OR before_values ->> 'authorId' = CAST(? AS text)
                           OR after_values ->> 'authorId' = CAST(? AS text)
                           OR before_values -> 'professorIds' @> jsonb_build_array(CAST(? AS bigint))
                           OR after_values -> 'professorIds' @> jsonb_build_array(CAST(? AS bigint)))
                """, Boolean.class, userId, userId, userId, userId, userId, userId, userId, userId, userId, userId, userId));
        if (referenced) {
            user.changeStatus(DISABLED);
            return Deletion.RETAINED_DISABLED;
        }
        users.delete(user);
        users.flush();
        return Deletion.DELETED;
    }

    private Account createProfessor(Registration input) {
        String username = AccountCredentials.validateUsername(input.username());
        AccountCredentials.validatePassword(input.password(), input.passwordConfirmation());
        requireAvailableUsername(username, null);
        return view(save(new User(username, passwords.encode(input.password()), PROFESSOR, PENDING_APPROVAL,
                house(input.houseId()), false)));
    }

    private User managedProfessor(long actorId, long userId) {
        access.headmaster(actorId);
        lockUser(userId);
        User user = findUser(userId);
        if (user.getRole() != PROFESSOR) {
            throw new ServiceException(FORBIDDEN, "The headmaster account cannot be managed here");
        }
        return user;
    }

    private void lockUser(long userId) {
        if (jdbc.queryForList("SELECT id FROM users WHERE id = ? FOR UPDATE", Long.class, userId).isEmpty()) {
            throw new ServiceException(NOT_FOUND, "User not found");
        }
    }

    private User findUser(long id) {
        return users.findById(id).orElseThrow(() -> new ServiceException(NOT_FOUND, "User not found"));
    }

    private Account transition(User user, UserStatus expected, UserStatus target) {
        if (user.getStatus() != expected) {
            throw new ServiceException(CONFLICT, "Account status does not allow this operation");
        }
        user.changeStatus(target);
        if (target != APPROVED) {
            sessions.revokeAfterCommit(user.getUsername());
        }
        return view(user);
    }

    private House house(Long id) {
        return id == null ? null : houses.findById(id)
                .orElseThrow(() -> new ServiceException(NOT_FOUND, "House not found"));
    }

    private void requireAvailableUsername(String username, Long ownerId) {
        if (users.findByNormalizedUsername(username).stream().anyMatch(user -> !user.getId().equals(ownerId))) {
            throw new ServiceException(CONFLICT, "Username is already in use");
        }
    }

    private User save(User user) {
        try {
            return users.saveAndFlush(user);
        } catch (DataIntegrityViolationException exception) {
            if (exception.getCause() instanceof org.hibernate.exception.ConstraintViolationException violation
                    && "users_username_uk".equals(violation.getConstraintName())) {
                throw new ServiceException(CONFLICT, "Username is already in use");
            }
            throw exception;
        }
    }

    private static Account view(User user) {
        House house = user.getHouse();
        return new Account(user.getId(), user.getUsername(), user.getRole(), user.getStatus(),
                house == null ? null : house.getId(), house == null ? null : house.getCode(),
                user.getCreatedAt(), user.isMustChangePassword());
    }
}
