package com.dbhattarai.firm.publicsite.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Real-time IST operating status for a firm office hub.
 */
public record OfficeStatusDto(
        @JsonProperty("isOpen") boolean isOpen,
        String statusBadge,
        String currentIST
) {}
