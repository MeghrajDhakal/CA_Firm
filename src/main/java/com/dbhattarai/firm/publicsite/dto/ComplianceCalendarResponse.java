package com.dbhattarai.firm.publicsite.dto;

import java.util.List;

/**
 * Response payload for GET /api/compliance/calendar.
 */
public record ComplianceCalendarResponse(
        boolean success,
        int year,
        int month,
        int daysInMonth,
        int startDayOffset,
        List<CalendarDayDto> days
) {}
