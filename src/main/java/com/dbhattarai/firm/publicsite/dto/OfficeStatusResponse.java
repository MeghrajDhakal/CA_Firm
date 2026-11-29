package com.dbhattarai.firm.publicsite.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Response payload for GET /api/offices/{id}/status.
 */
public record OfficeStatusResponse(
        boolean success,
        String id,
        @JsonProperty("isOpen") boolean isOpen,
        String statusBadge,
        String currentIST
) {}
