package com.dbhattarai.firm.publicsite.dto;

/**
 * Request payload for POST /api/consultations/quick-callback.
 * Uses Object for isPriority so string values such as "false" are parsed safely without truthy coercion.
 */
public record QuickCallbackRequest(
        String name,
        String phone,
        String topic,
        Object isPriority
) {}
