package com.dbhattarai.firm.practice;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record RegisterUdinRequest(
    @NotBlank(message = "UDIN is required")
    @Pattern(regexp = "^[0-9]{8}[A-Za-z0-9]{10}$", message = "UDIN must match 18-character ICAI format")
    String udin,

    @NotNull(message = "engagementId is required")
    Long engagementId,

    @NotBlank(message = "partnerMembershipNo is required")
    @Pattern(regexp = "^[0-9]{6}$", message = "Partner membership number must be 6 digits")
    String partnerMembershipNo,

    @NotBlank(message = "documentType is required")
    @Size(max = 80)
    String documentType,

    @Size(max = 300)
    String documentDescription
) {}
