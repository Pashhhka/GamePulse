package com.gamepulse.identity.api;

import com.gamepulse.identity.application.IdentityFailure;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class ApiProblemHandler {
    @ExceptionHandler(IdentityFailure.class)
    ResponseEntity<ProblemDetail> identity(IdentityFailure failure) {
        return switch (failure.reason()) {
            case INVALID_REQUEST -> response(ApiProblem.INVALID_REQUEST);
            case EMAIL_ALREADY_EXISTS -> response(ApiProblem.EMAIL_ALREADY_EXISTS);
            case INVALID_CREDENTIALS -> response(ApiProblem.INVALID_CREDENTIALS);
            case UNAUTHORIZED -> response(ApiProblem.UNAUTHORIZED);
        };
    }

    @ExceptionHandler(ApiProblem.Failure.class)
    ResponseEntity<ProblemDetail> security(ApiProblem.Failure failure) {
        return response(failure.problem);
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<ProblemDetail> invalidRequest() {
        return response(ApiProblem.INVALID_REQUEST);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> other(Exception failure) {
        if (failure instanceof ErrorResponse error && error.getStatusCode().is4xxClientError()) {
            HttpStatus status = HttpStatus.valueOf(error.getStatusCode().value());
            ProblemDetail body = ProblemDetail.forStatusAndDetail(status, status.getReasonPhrase());
            body.setProperty("code", status.name());
            return ResponseEntity.status(status).headers(error.getHeaders())
                    .contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
        }
        return response(ApiProblem.INTERNAL_ERROR);
    }

    private ResponseEntity<ProblemDetail> response(ApiProblem problem) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(problem.status, problem.detail);
        body.setProperty("code", problem.name());
        ResponseEntity.BodyBuilder response = ResponseEntity.status(problem.status)
                .contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (problem == ApiProblem.UNAUTHORIZED) {
            response.header(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
        }
        return response.body(body);
    }
}
