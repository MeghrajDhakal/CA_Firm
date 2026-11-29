package com.dbhattarai.firm.publicsite.dto;

/**
 * Health check response payload matching the Express gateway diagnostics contract.
 */
public record HealthResponse(
        String status,
        String timestamp,
        HealthServicesDto services,
        String version
) {
    public record HealthServicesDto(
            String gateway,
            String complianceService,
            String consultationService,
            String officesService
    ) {}
}
