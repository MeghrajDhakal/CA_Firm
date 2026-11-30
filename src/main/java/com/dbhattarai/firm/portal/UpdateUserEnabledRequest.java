package com.dbhattarai.firm.portal;

import jakarta.validation.constraints.NotNull;

public record UpdateUserEnabledRequest(
    @NotNull(message = "enabled flag is required")
    Boolean enabled
) {
}
