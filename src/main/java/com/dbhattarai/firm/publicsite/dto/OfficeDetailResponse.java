package com.dbhattarai.firm.publicsite.dto;

/**
 * Response payload for GET /api/offices/{id}.
 */
public record OfficeDetailResponse(boolean success, OfficeDto office) {}
