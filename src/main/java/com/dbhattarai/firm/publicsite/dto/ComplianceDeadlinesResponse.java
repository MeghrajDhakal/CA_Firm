package com.dbhattarai.firm.publicsite.dto;

import java.util.List;

/**
 * Response payload for GET /api/compliance/deadlines.
 */
public record ComplianceDeadlinesResponse(
        boolean success,
        String referenceDate,
        List<ComplianceDeadlineDto> deadlines
) {}
