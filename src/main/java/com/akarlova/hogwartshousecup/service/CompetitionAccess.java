package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.Competition;
import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.entity.UserRole;
import com.akarlova.hogwartshousecup.entity.UserStatus;
import com.akarlova.hogwartshousecup.repository.CompetitionRepository;
import com.akarlova.hogwartshousecup.repository.UserRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Set;

import static com.akarlova.hogwartshousecup.entity.CompetitionStatus.FINALIZING;
import static com.akarlova.hogwartshousecup.entity.CompetitionStatus.IN_PROGRESS;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.FORBIDDEN;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.NOT_FOUND;

@Component
class CompetitionAccess {

    private final CompetitionRepository competitions;
    private final UserRepository users;
    private final JdbcTemplate jdbc;

    CompetitionAccess(CompetitionRepository competitions, UserRepository users, JdbcTemplate jdbc) {
        this.competitions = competitions;
        this.users = users;
        this.jdbc = jdbc;
    }

    Competition lock(long id) {
        return competitions.findForUpdate(id)
                .orElseThrow(() -> new ServiceException(NOT_FOUND, "Competition not found"));
    }

    void requireFreeActiveSlot() {
        // Share the catalog with activations, but exclude house deletion until commit.
        jdbc.execute("LOCK TABLE houses IN SHARE MODE");
        if (jdbc.queryForObject("SELECT count(*) FROM houses", Long.class) != HouseCode.values().length) {
            throw new ServiceException(CONFLICT, "All four canonical houses are required");
        }
        requireNoActiveCompetition();
    }

    void lockCatalogForDeletion() {
        jdbc.execute("LOCK TABLE houses IN SHARE ROW EXCLUSIVE MODE");
        requireNoActiveCompetition();
    }

    boolean hasActiveCompetition() {
        return competitions.existsByStatusIn(Set.of(IN_PROGRESS, FINALIZING));
    }

    private void requireNoActiveCompetition() {
        if (hasActiveCompetition()) {
            throw new ServiceException(CONFLICT, "Another competition is active");
        }
    }

    void flushActiveTransition() {
        try {
            competitions.flush();
        } catch (DataIntegrityViolationException exception) {
            if (exception.getCause() instanceof ConstraintViolationException violation
                    && "competitions_single_active_uk".equals(violation.getConstraintName())) {
                throw new ServiceException(CONFLICT, "Another competition is active");
            }
            throw exception;
        }
    }

    User approved(long actorId) {
        return users.findById(actorId).filter(user -> user.getStatus() == UserStatus.APPROVED)
                .orElseThrow(() -> new ServiceException(FORBIDDEN, "An approved account is required"));
    }

    User headmaster(long actorId) {
        User user = approved(actorId);
        if (user.getRole() != UserRole.HEADMASTER) {
            throw new ServiceException(FORBIDDEN, "The headmaster role is required");
        }
        return user;
    }
}
