package com.dbhattarai.firm.publicsite.dto;

/**
 * Request payload for POST /api/consultations/book.
 */
public record BookConsultationRequest(
        String clientName,
        String clientPhone,
        String practiceArea,
        String office,
        String mode,
        String notes
) {}
