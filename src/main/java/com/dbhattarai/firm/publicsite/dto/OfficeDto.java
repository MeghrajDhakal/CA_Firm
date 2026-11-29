package com.dbhattarai.firm.publicsite.dto;

import java.util.List;

/**
 * Office chamber metadata combined with real-time IST availability status.
 */
public record OfficeDto(
        String id,
        String name,
        String state,
        String address,
        String phone,
        String landline,
        String email,
        String mapsUrl,
        String hours,
        List<Integer> operatingDays,
        Number openHour,
        Number closeHour,
        String description,
        OfficeStatusDto status
) {}
