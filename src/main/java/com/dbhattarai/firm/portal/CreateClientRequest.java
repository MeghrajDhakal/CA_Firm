package com.dbhattarai.firm.portal;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request payload for creating a client record (admin-only).
 */
public record CreateClientRequest(
    @NotBlank(message = "Client name is required")
    @Size(max = 150, message = "Client name must not exceed 150 characters")
    String name,

    @Size(max = 20, message = "PAN must not exceed 20 characters")
    String pan,

    @Size(max = 25, message = "GSTIN must not exceed 25 characters")
    String gstin,

    @NotBlank(message = "Phone is required")
    @Size(max = 25, message = "Phone must not exceed 25 characters")
    String phone,

    @Email(message = "Email must be valid")
    @Size(max = 120, message = "Email must not exceed 120 characters")
    String email,

    @Size(max = 40, message = "Office hub must not exceed 40 characters")
    String officeHub
) {
}
