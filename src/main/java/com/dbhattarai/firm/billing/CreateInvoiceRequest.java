package com.dbhattarai.firm.billing;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Request payload for creating a client tax invoice (admin-only).
 */
public record CreateInvoiceRequest(
    @Size(max = 50, message = "Invoice number must not exceed 50 characters")
    String invoiceNumber,

    Long clientId,

    Long taskId,

    LocalDate issueDate,

    LocalDate dueDate,

    @DecimalMin(value = "0.00", inclusive = true, message = "Subtotal must be >= 0")
    @Digits(integer = 10, fraction = 2, message = "Subtotal must have at most 10 integer digits and 2 decimal places")
    BigDecimal subtotal,

    @DecimalMin(value = "0.00", inclusive = true, message = "GST rate must be >= 0")
    @DecimalMax(value = "100.00", inclusive = true, message = "GST rate must be <= 100")
    @Digits(integer = 3, fraction = 2, message = "GST rate must have at most 3 integer digits and 2 decimal places")
    BigDecimal gstRate,

    InvoiceStatus status,

    @Size(max = 500, message = "Notes must not exceed 500 characters")
    String notes
) {
}
