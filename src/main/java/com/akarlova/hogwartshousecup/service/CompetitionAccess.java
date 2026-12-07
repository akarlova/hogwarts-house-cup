package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.Competition;
import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.entity.UserRole;
import com.akarlova.hogwartshousecup.entity.UserStatus;
import com.akarlova.hogwartshousecup.repository.CompetitionRepository;
import com.akarlova.hogwartshousecup.repository.UserRepository;
import org.springframework.stereotype.Component;

import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.FORBIDDEN;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.NOT_FOUND;

@Component
class CompetitionAccess {

    private final CompetitionRepository competitions;
    private final UserRepository users;

    CompetitionAccess(CompetitionRepository competitions, UserRepository users) {
        this.competitions = competitions;
        this.users = users;
    }

    Competition lock(long id) {
        return competitions.findForUpdate(id)
                .orElseThrow(() -> new ServiceException(NOT_FOUND, "Competition not found"));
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
