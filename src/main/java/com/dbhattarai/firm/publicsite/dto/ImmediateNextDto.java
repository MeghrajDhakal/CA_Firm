package com.dbhattarai.firm.publicsite.dto;

/**
 * Closest statutory deadline summary displayed on the radar card.
 */
public record ImmediateNextDto(
        String title,
        String dueFormatted,
        String daysText,
        String category
) {}
