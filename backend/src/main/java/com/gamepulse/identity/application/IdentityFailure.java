package com.gamepulse.identity.application;

public final class IdentityFailure extends RuntimeException {
    public enum Reason { INVALID_REQUEST, EMAIL_ALREADY_EXISTS, INVALID_CREDENTIALS, UNAUTHORIZED }

    private final Reason reason;

    public IdentityFailure(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
