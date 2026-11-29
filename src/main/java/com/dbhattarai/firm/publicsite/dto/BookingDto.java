package com.dbhattarai.firm.publicsite.dto;

/**
 * Persisted consultation booking representation returned by the API.
 */
public record BookingDto(
        String bookingId,
        String clientName,
        String clientPhone,
        String practiceArea,
        String office,
        String mode,
        String notes,
        String whatsappUrl,
        String createdAt
) {}
