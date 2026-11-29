package com.dbhattarai.firm.publicsite.exception;

/**
 * Exception thrown when a requested public resource (such as an office hub) does not exist.
 */
public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException(String message) {
        super(message);
    }
}
