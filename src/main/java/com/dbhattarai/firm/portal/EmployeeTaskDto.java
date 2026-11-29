package com.dbhattarai.firm.portal;

import java.time.LocalDate;

/**
 * Restricted task view for {@code ROLE_EMPLOYEE} containing zero financial or billing fields.
 */
public record EmployeeTaskDto(
    Long id,
    String title,
    String clientName,
    String description,
    TaskStatus status,
    LocalDate deadline
) {

    public static EmployeeTaskDto from(Task task) {
        return new EmployeeTaskDto(
            task.getId(),
            task.getTitle(),
            task.getClient().getName(),
            task.getDescription(),
            task.getStatus(),
            task.getDeadline()
        );
    }
}
