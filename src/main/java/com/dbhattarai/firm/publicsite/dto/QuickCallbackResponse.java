package com.dbhattarai.firm.publicsite.dto;

/**
 * Response payload for POST /api/consultations/quick-callback.
 */
public record QuickCallbackResponse(
        boolean success,
        String message,
        CallbackDto callback
) {}
