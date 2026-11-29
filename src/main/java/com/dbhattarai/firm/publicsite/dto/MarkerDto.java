package com.dbhattarai.firm.publicsite.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * Calendar marker metadata matching statutory-data.json.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MarkerDto(
        Integer day,
        List<Integer> days,
        List<Integer> months,
        String color,
        String label
) {}
