package com.dbhattarai.firm.publicsite.dto;

import java.util.List;
import java.util.Map;

/**
 * Response payload for GET /api/compliance/rules.
 */
public record ComplianceRulesResponse(
        boolean success,
        List<ComplianceRuleDto> rules,
        Map<String, MarkerDto> markers
) {}
