package com.dbhattarai.firm.billing;

import com.dbhattarai.firm.portal.Client;
import com.dbhattarai.firm.portal.Task;
import com.dbhattarai.firm.portal.User;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/**
 * Admin-only invoice view returned by billing endpoints.
 */
public record InvoiceDto(
    Long id,
    String invoiceNumber,
    Long clientId,
    String clientName,
    String clientPan,
    String clientGstin,
    Long taskId,
    String taskTitle,
    LocalDate issueDate,
    LocalDate dueDate,
    BigDecimal subtotal,
    BigDecimal gstRate,
    BigDecimal gstAmount,
    BigDecimal totalAmount,
    InvoiceStatus status,
    String notes,
    Long createdById,
    String createdByName,
    Instant createdAt
) {

    public static InvoiceDto from(Invoice invoice) {
        Client client = invoice.getClient();
        Task task = invoice.getTask();
        User createdBy = invoice.getCreatedBy();

        return new InvoiceDto(
            invoice.getId(),
            invoice.getInvoiceNumber(),
            client != null ? client.getId() : null,
            client != null ? client.getName() : null,
            client != null ? client.getPan() : null,
            client != null ? client.getGstin() : null,
            task != null ? task.getId() : null,
            task != null ? task.getTitle() : null,
            invoice.getIssueDate(),
            invoice.getDueDate(),
            invoice.getSubtotal(),
            invoice.getGstRate(),
            invoice.getGstAmount(),
            invoice.getTotalAmount(),
            invoice.getStatus(),
            invoice.getNotes(),
            createdBy != null ? createdBy.getId() : null,
            createdBy != null ? createdBy.getFullName() : null,
            invoice.getCreatedAt()
        );
    }
}
