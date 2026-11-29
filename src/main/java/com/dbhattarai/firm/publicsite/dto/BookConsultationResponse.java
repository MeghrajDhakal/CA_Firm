package com.dbhattarai.firm.publicsite.dto;

/**
 * Response payload for POST /api/consultations/book.
 */
public record BookConsultationResponse(
        boolean success,
        String message,
        BookingDto booking
) {}
