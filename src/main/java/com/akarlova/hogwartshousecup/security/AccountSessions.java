package com.akarlova.hogwartshousecup.security;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class AccountSessions {

    private record Revoke(String username) {
    }

    private final ApplicationEventPublisher events;
    private final FindByIndexNameSessionRepository<? extends Session> sessions;

    AccountSessions(ApplicationEventPublisher events, FindByIndexNameSessionRepository<? extends Session> sessions) {
        this.events = events;
        this.sessions = sessions;
    }

    public void revokeAfterCommit(String username) {
        events.publishEvent(new Revoke(username));
    }

    @TransactionalEventListener
    void revoke(Revoke event) {
        sessions.findByPrincipalName(event.username()).keySet().forEach(sessions::deleteById);
    }
}
