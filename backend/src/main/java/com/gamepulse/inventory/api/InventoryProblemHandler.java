package com.gamepulse.inventory.api;

import com.gamepulse.agent.application.AgentProvisioning.InvalidInitialSettings;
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
@RestControllerAdvice(assignableTypes = InventoryController.class)
class InventoryProblemHandler {
    @ExceptionHandler(InventoryFailure.class)
    ResponseEntity<ProblemDetail> inventory(InventoryFailure failure) {
        return switch (failure.reason()) {
            case INVALID_REQUEST -> invalid();
            case RESOURCE_NOT_FOUND -> response(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "Resource not found.");
            case HOST_NOT_EMPTY -> response(HttpStatus.CONFLICT, "HOST_NOT_EMPTY", "The host has game servers.");
            case SELECTOR_ALREADY_EXISTS -> response(HttpStatus.CONFLICT, "SELECTOR_ALREADY_EXISTS",
                    "The runtime selector is already registered on this host.");
        };
    }

    @ExceptionHandler({InvalidInitialSettings.class, InvalidSelector.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ProblemDetail> invalid() {
        return response(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Request data is invalid.");
    }

    private static ResponseEntity<ProblemDetail> response(HttpStatus status, String code, String message) {
        var body = ProblemDetail.forStatusAndDetail(status, message);
        body.setProperty("code", code);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(body);
    }
}
