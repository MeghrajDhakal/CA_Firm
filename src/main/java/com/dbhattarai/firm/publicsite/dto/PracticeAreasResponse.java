package com.dbhattarai.firm.publicsite.dto;

import java.util.List;

/**
 * Response payload for GET /api/consultations/practice-areas.
 */
public record PracticeAreasResponse(
        boolean success,
        List<PracticeAreaDto> practiceAreas,
        List<OfficeHubOptionDto> officeHubs
) {}
