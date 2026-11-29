package com.dbhattarai.firm.portal;

import jakarta.validation.constraints.NotNull;

/**
 * Request payload for updating a task's workflow status.
 */
public record UpdateTaskStatusRequest(
    @NotNull(message = "Task status is required")
    TaskStatus status
) {
}
