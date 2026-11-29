package com.dbhattarai.firm.publicsite.dto;

/**
 * Statutory filing urgency metadata calculated relative to an IST reference date.
 */
public record UrgencyDto(
        long daysLeft,
        String category,
        String statusBadge,
        String daysLeftText,
        String urgencyLevel
) {}
