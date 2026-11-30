package com.dbhattarai.firm.portal;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChangeOwnPasswordRequest(
    @NotBlank(message = "Current password is required")
    String currentPassword,

    @NotBlank(message = "New password is required")
    @Size(min = 12, max = 128, message = "New password must be between 12 and 128 characters")
    String newPassword
) {
}
