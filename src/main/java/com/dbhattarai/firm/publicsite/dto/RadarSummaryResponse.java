package com.dbhattarai.firm.publicsite.dto;

/**
 * Response payload for GET /api/compliance/radar-summary.
 */
public record RadarSummaryResponse(
        boolean success,
        String referenceDate,
        String fiscalQuarter,
        RadarCountsDto counts,
        ImmediateNextDto immediateNext
) {}
