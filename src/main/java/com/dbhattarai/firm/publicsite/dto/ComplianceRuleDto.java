package com.dbhattarai.firm.publicsite.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * Compliance rule payload matching statutory-data.json.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ComplianceRuleDto(
        String id,
        Integer dueDay,
        Integer dueMonth,
        List<TrancheDto> tranches,
        String frequency,
        String fixedTitle,
        String displayDate,
        @JsonProperty("desc") String desc,
        String penalty,
        String actionText,
        String practiceArea,
        String icon
) {}
