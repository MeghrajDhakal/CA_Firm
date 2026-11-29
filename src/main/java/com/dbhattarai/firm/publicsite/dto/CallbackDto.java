package com.dbhattarai.firm.publicsite.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Persisted quick callback representation returned by the API.
 */
public record CallbackDto(
        String id,
        String name,
        String phone,
        String topic,
        @JsonProperty("isPriority") boolean isPriority,
        String createdAt,
        String status
) {}
