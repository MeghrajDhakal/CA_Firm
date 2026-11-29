package com.dbhattarai.firm.publicsite.dto;

import java.util.List;

/**
 * Single day entry in the statutory calendar grid response.
 */
public record CalendarDayDto(int day, List<String> markers) {}
