package com.dbhattarai.firm.portal;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Request payload for creating a client engagement task (admin-only).
 * When {@code assignedToId} is omitted ({@code null}), the task enters the open pool.
 */
public record CreateTaskRequest(
    @NotBlank(message = "Task title is required")
    @Size(max = 180, message = "Task title must not exceed 180 characters")
    String title,

    String description,

    TaskStatus status,

    LocalDate deadline,

    @NotNull(message = "clientId is required")
    Long clientId,

    Long assignedToId,

    @DecimalMin(value = "0.00", inclusive = true, message = "Amount must be >= 0")
    @Digits(integer = 10, fraction = 2, message = "Amount must have at most 10 integer digits and 2 decimal places")
    BigDecimal amount
) {
}
