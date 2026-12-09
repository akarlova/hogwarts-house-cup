package com.akarlova.hogwartshousecup.security;

import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.entity.UserStatus;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.io.Serial;
import java.util.List;

public final class AccountPrincipal extends org.springframework.security.core.userdetails.User {

    @Serial
    private static final long serialVersionUID = 1L;

    private final long actorId;
    private final boolean mustChangePassword;
    private final String credentialFingerprint;

    AccountPrincipal(User account) {
        super(account.getUsername(), account.getPasswordHash(), account.getStatus() == UserStatus.APPROVED,
                true, true, true, List.of(new SimpleGrantedAuthority("ROLE_" + account.getRole().name())));
        actorId = account.getId();
        mustChangePassword = account.isMustChangePassword();
        credentialFingerprint = AccountCredentials.fingerprint(account.getPasswordHash());
    }

    public long actorId() {
        return actorId;
    }

    boolean mustChangePassword() {
        return mustChangePassword;
    }

    boolean matches(User current) {
        return current.getStatus() == UserStatus.APPROVED && getUsername().equals(current.getUsername())
                && getAuthorities().contains(new SimpleGrantedAuthority("ROLE_" + current.getRole().name()))
                && credentialFingerprint.equals(AccountCredentials.fingerprint(current.getPasswordHash()));
    }
}
