package com.rikkei.oms.exception;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    public record ErrorResponse(int status, String message, LocalDateTime timestamp) {}

    public record ValidationErrorResponse(int status, Map<String, String> errors, LocalDateTime timestamp) {}

    /**
     * Handles ResponseStatusException thrown from service layer.
     * Returns standardized ErrorResponse with HTTP status code, message, and timestamp.
     * 
     * Maps to validation errors with status codes like:
     * - 400 Bad Request: Invalid status transitions, duplicate product IDs, invalid quantities
     * - 404 Not Found: Customer, product, or order not found
     * - 409 Conflict: Insufficient stock availability
     */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ErrorResponse> handleStatusException(ResponseStatusException ex) {
        String message = ex.getReason() != null ? ex.getReason() : "An error occurred";
        ErrorResponse error = new ErrorResponse(
                ex.getStatusCode().value(),
                message,
                LocalDateTime.now()
        );
        return ResponseEntity.status(ex.getStatusCode()).body(error);
    }

    /**
     * Handles MethodArgumentNotValidException from request validation.
     * Returns ValidationErrorResponse with field-level error messages map.
     * 
     * Collects all field validation errors (e.g., @NotNull, @NotEmpty, @Min, etc.)
     * and returns them in a field-keyed map for client-side error handling.
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ValidationErrorResponse> handleValidationException(MethodArgumentNotValidException ex) {
        Map<String, String> fieldErrors = new HashMap<>();
        ex.getBindingResult().getFieldErrors()
                .forEach(err -> fieldErrors.put(err.getField(), err.getDefaultMessage()));

        ValidationErrorResponse response = new ValidationErrorResponse(
                HttpStatus.BAD_REQUEST.value(),
                fieldErrors,
                LocalDateTime.now()
        );
        return ResponseEntity.badRequest().body(response);
    }

    /**
     * Handles DataIntegrityViolationException from database constraint violations.
     * Common causes:
     * - Duplicate Idempotency-Key during concurrent order creation
     * - Foreign key constraint violations
     * - Unique constraint violations
     * 
     * Returns 409 Conflict status code.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse> handleDataIntegrityViolation(DataIntegrityViolationException ex) {
        String message = "Data integrity violation: " + ex.getMostSpecificCause().getMessage();
        ErrorResponse error = new ErrorResponse(
                HttpStatus.CONFLICT.value(),
                message,
                LocalDateTime.now()
        );
        return ResponseEntity.status(HttpStatus.CONFLICT).body(error);
    }

    /**
     * Handles EntityNotFoundException when a requested entity is not found.
     * Returns 404 Not Found status code.
     */
    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleEntityNotFound(EntityNotFoundException ex) {
        ErrorResponse error = new ErrorResponse(
                HttpStatus.NOT_FOUND.value(),
                ex.getMessage(),
                LocalDateTime.now()
        );
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(error);
    }

    /**
     * Handles IllegalStateException for invalid business logic states.
     * Common causes:
     * - Insufficient stock available for order
     * - Invalid status transitions
     * - Invalid state for operation
     * 
     * Returns 400 Bad Request or 409 Conflict depending on context.
     */
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ErrorResponse> handleIllegalState(IllegalStateException ex) {
        ErrorResponse error = new ErrorResponse(
                HttpStatus.BAD_REQUEST.value(),
                ex.getMessage(),
                LocalDateTime.now()
        );
        return ResponseEntity.badRequest().body(error);
    }

    /**
     * Handles IllegalArgumentException for invalid input arguments.
     * Common causes:
     * - Invalid enum values
     * - Invalid status values
     * - Duplicate product IDs in items list
     * 
     * Returns 400 Bad Request status code.
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleIllegalArgument(IllegalArgumentException ex) {
        ErrorResponse error = new ErrorResponse(
                HttpStatus.BAD_REQUEST.value(),
                ex.getMessage(),
                LocalDateTime.now()
        );
        return ResponseEntity.badRequest().body(error);
    }

    /**
     * Generic fallback handler for all uncaught exceptions.
     * Returns 500 Internal Server Error with generic message for security.
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleGenericException(Exception ex) {
        ErrorResponse error = new ErrorResponse(
                HttpStatus.INTERNAL_SERVER_ERROR.value(),
                "An unexpected error occurred",
                LocalDateTime.now()
        );
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(error);
    }
}
