package com.akarlova.hogwartshousecup.security;

import com.akarlova.hogwartshousecup.service.ServiceException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.INVALID_INPUT;

public final class AccountCredentials {

    private AccountCredentials() {
    }

    public static String normalizeUsername(String username) {
        return username.strip().toLowerCase(Locale.ROOT);
    }

    public static String validateUsername(String username) {
        String normalized = normalizeUsername(username);
        if (normalized.length() < 3 || normalized.length() > 100
                || normalized.chars().anyMatch(Character::isISOControl)) {
            throw new ServiceException(INVALID_INPUT, "Username must contain 3 to 100 characters without control characters");
        }
        return normalized;
    }

    static boolean fitsBcrypt(CharSequence password) {
        return password != null && password.toString().getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    public static void validatePassword(String password, String confirmation) {
        if (password == null || password.isBlank() || password.length() < 12 || !fitsBcrypt(password)) {
            throw new ServiceException(INVALID_INPUT, "Password must contain at least 12 characters and at most 72 UTF-8 bytes");
        }
        if (!password.equals(confirmation)) {
            throw new ServiceException(INVALID_INPUT, "Password confirmation does not match");
        }
    }

    static String fingerprint(String hash) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(hash.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
