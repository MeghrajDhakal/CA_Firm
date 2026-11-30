package com.dbhattarai.firm.portal;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Admin request to create a staff portal account ({@code EMPLOYEE} or {@code ADMIN}).
 */
public record CreateUserRequest(
    @NotBlank(message = "Username is required")
    @Pattern(regexp = "^[A-Za-z0-9._@-]{3,80}$",
             message = "Username must be 3-80 chars matching [A-Za-z0-9._@-]")
    String username,

    @NotBlank(message = "Full name is required")
    @Size(max = 120, message = "Full name must not exceed 120 characters")
    String fullName,

    @NotBlank(message = "Role is required (EMPLOYEE or ADMIN)")
    String role,

    @NotBlank(message = "Password is required")
    @Size(min = 12, max = 128, message = "Password must be between 12 and 128 characters")
    String password
) {
}
