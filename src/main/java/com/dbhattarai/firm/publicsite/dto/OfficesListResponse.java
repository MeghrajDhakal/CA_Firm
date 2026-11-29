package com.dbhattarai.firm.publicsite.dto;

import java.util.List;

/**
 * Response payload for GET /api/offices.
 */
public record OfficesListResponse(
        boolean success,
        int count,
        List<OfficeDto> offices
) {}
