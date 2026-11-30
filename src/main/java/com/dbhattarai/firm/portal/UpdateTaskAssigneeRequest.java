package com.dbhattarai.firm.portal;

/**
 * Request body for admin task assignment or unassignment (null returns task to open pool).
 */
public record UpdateTaskAssigneeRequest(
    Long assigneeId
) {
}
