package com.gamepulse.identity.api;

import org.springframework.http.HttpStatus;

public enum ApiProblem {
    INVALID_REQUEST(HttpStatus.BAD_REQUEST, "Request data is invalid."),
    EMAIL_ALREADY_EXISTS(HttpStatus.CONFLICT, "Email is already registered."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Email or password is invalid."),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "A valid user token is required."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "This operation is not allowed."),
    REQUEST_TOO_LARGE(HttpStatus.CONTENT_TOO_LARGE, "Request body exceeds 8192 bytes."),
    RATE_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "Too many requests. Try again later."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "An internal error occurred.");

    final HttpStatus status;
    final String detail;

    ApiProblem(HttpStatus status, String detail) {
        this.status = status;
        this.detail = detail;
    }

    public Failure failure() {
        return new Failure(this);
    }

    public static final class Failure extends RuntimeException {
        final ApiProblem problem;

        private Failure(ApiProblem problem) {
            super(problem.name());
            this.problem = problem;
        }
    }
}
