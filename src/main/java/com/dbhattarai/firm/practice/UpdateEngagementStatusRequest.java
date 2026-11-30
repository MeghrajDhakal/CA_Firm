package com.dbhattarai.firm.practice;

import jakarta.validation.constraints.NotNull;

public record UpdateEngagementStatusRequest(
    @NotNull(message = "status is required") EngagementStatus status
) {}
