package com.dbhattarai.firm.publicsite.controller;

import com.dbhattarai.firm.publicsite.dto.HealthResponse;
import com.dbhattarai.firm.publicsite.dto.HealthResponse.HealthServicesDto;
import java.time.Instant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Gateway diagnostics health check endpoint.
 */
@RestController
public class HealthController {

    private static final String VERSION = "2.1.0-modern";

    @GetMapping("/health")
    public HealthResponse health() {
        return new HealthResponse(
                "healthy",
                Instant.now().toString(),
                new HealthServicesDto("online", "online", "online", "online"),
                VERSION
        );
    }
}
