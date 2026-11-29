package com.dbhattarai.firm.portal;

/**
 * Thrown when a requested portal resource (task, client, or user) does not exist.
 */
public class ResourceNotFoundException extends RuntimeException {

    public ResourceNotFoundException(String message) {
        super(message);
    }
}
