package com.dbhattarai.firm.portal;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Full engagement task view exposed exclusively to {@code ROLE_ADMIN}.
 */
public record AdminTaskDto(
    Long id,
    String title,
    String description,
    TaskStatus status,
    LocalDate deadline,
    Long clientId,
    String clientName,
    Long assignedToId,
    String assignedToName,
    BigDecimal amount,
    BillingStatus billingStatus,
    String invoiceNumber,
    Instant createdAt,
    Instant updatedAt
) {

    public static AdminTaskDto from(Task task) {
        return new AdminTaskDto(
            task.getId(),
            task.getTitle(),
            task.getDescription(),
            task.getStatus(),
            task.getDeadline(),
            task.getClient().getId(),
            task.getClient().getName(),
            task.getAssignedTo().getId(),
            task.getAssignedTo().getFullName(),
            task.getAmount(),
            task.getBillingStatus(),
            task.getInvoiceNumber(),
            task.getCreatedAt(),
            task.getUpdatedAt()
        );
    }
}
