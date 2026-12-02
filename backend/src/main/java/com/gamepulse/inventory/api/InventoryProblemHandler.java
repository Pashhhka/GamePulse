package com.gamepulse.inventory.api;

import com.gamepulse.agent.application.AgentProvisioning.InvalidInitialSettings;
import com.gamepulse.agent.application.AgentFailure;
import org.springframework.http.HttpHeaders;
import com.gamepulse.inventory.application.InventoryFailure;
import com.gamepulse.inventory.domain.RuntimeSelection.InvalidSelector;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice(assignableTypes = {InventoryController.class, AgentController.class, MonitoringController.class})
class InventoryProblemHandler {
    @ExceptionHandler(InventoryFailure.class)
    ResponseEntity<ProblemDetail> inventory(InventoryFailure failure) {
        return switch (failure.reason()) {
            case INVALID_REQUEST -> invalid();
            case RESOURCE_NOT_FOUND -> response(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "Resource not found.");
            case HOST_NOT_EMPTY -> response(HttpStatus.CONFLICT, "HOST_NOT_EMPTY", "The host has game servers.");
            case SELECTOR_ALREADY_EXISTS -> response(HttpStatus.CONFLICT, "SELECTOR_ALREADY_EXISTS",
                    "The runtime selector is already registered on this host.");
            case MACHINE_ID_MISMATCH -> response(HttpStatus.CONFLICT, "MACHINE_ID_MISMATCH", "Host identity differs.");
        };
    }

    @ExceptionHandler({InvalidInitialSettings.class, InvalidSelector.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ProblemDetail> invalid() {
        return response(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Request data is invalid.");
    }

    @ExceptionHandler(AgentFailure.class)
    ResponseEntity<ProblemDetail> agent(AgentFailure failure) {
        var reason = failure.reason();
        return switch (reason) {
            case INVALID_REQUEST -> invalid();
            case INVALID_ENROLLMENT_TOKEN -> response(HttpStatus.UNAUTHORIZED, reason.name(),
                    "A valid enrollment token is required.");
            case INVALID_AGENT_TOKEN -> {
                var body = ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "A valid agent token is required.");
                body.setProperty("code", reason.name());
                yield ResponseEntity.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_PROBLEM_JSON)
                        .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer").body(body);
            }
            default -> response(HttpStatus.CONFLICT, reason.name(), "Agent state or configuration conflicts.");
        };
    }

    @ExceptionHandler(AgentController.RequestLimit.class)
    ResponseEntity<ProblemDetail> limit(AgentController.RequestLimit failure) {
        var body = ProblemDetail.forStatusAndDetail(failure.status, failure.status.getReasonPhrase());
        body.setProperty("code", failure.code);
        var builder = ResponseEntity.status(failure.status).contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (failure.delay > 0) {
            builder.header(HttpHeaders.RETRY_AFTER, Long.toString(failure.delay));
        }
        return builder.body(body);
    }

    private static ResponseEntity<ProblemDetail> response(HttpStatus status, String code, String message) {
        var body = ProblemDetail.forStatusAndDetail(status, message);
        body.setProperty("code", code);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }
}
