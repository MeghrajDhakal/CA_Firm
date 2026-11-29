package com.dbhattarai.firm.publicsite.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * Compliance rule combined with computed IST due date and urgency classification.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ComplianceDeadlineDto(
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
        String icon,
        String computedDueDate,
        String dueFormatted,
        UrgencyDto urgency
) {}
