package com.dbhattarai.firm.publicsite.dto;

import java.util.List;

/**
 * Admin-only response payload for GET /api/consultations/inquiries.
 */
public record InquiriesResponse(
        boolean success,
        long consultationsCount,
        long callbacksCount,
        List<BookingDto> recentConsultations,
        List<CallbackDto> recentCallbacks
) {}
