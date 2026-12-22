package com.rikkei.oms.exception;

/**
 * Exception thrown when a requested entity is not found in the database.
 * 
 * This exception is typically used in service layer when an entity lookup fails
 * (e.g., customer not found, product not found, order not found).
 * 
 * The GlobalExceptionHandler catches this exception and returns HTTP 404 Not Found
 * with a standardized ErrorResponse containing the status, message, and timestamp.
 */
public class EntityNotFoundException extends RuntimeException {
    public EntityNotFoundException(String message) {
        super(message);
    }

    public EntityNotFoundException(String message, Throwable cause) {
        super(message, cause);
    }
}
