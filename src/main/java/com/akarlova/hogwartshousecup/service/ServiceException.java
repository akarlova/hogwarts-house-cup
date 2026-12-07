package com.akarlova.hogwartshousecup.service;

public class ServiceException extends RuntimeException {

    public enum Kind {
        NOT_FOUND,
        INVALID_INPUT,
        FORBIDDEN,
        CONFLICT
    }

    private final Kind kind;

    public ServiceException(Kind kind, String message) {
        super(message);
        this.kind = kind;
    }

    public Kind getKind() {
        return kind;
    }
}
