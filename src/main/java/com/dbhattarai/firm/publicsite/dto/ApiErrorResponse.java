package com.dbhattarai.firm.publicsite.dto;

/**
 * Uniform JSON error response payload for public REST APIs.
 */
public record ApiErrorResponse(boolean success, String error) {}
