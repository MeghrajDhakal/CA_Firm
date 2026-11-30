package com.dbhattarai.firm.portal;

/**
 * Thrown when an optimistic/conditional state mutation conflicts (HTTP 409 Conflict).
 */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
