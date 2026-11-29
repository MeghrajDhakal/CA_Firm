package com.dbhattarai.firm.publicsite.dto;

/**
 * Urgency bucket counts for the compliance radar summary.
 */
public record RadarCountsDto(int total, int critical, int upcoming, int open) {}
