package com.dbhattarai.firm.publicsite.controller;

import com.dbhattarai.firm.publicsite.dto.HealthResponse;
import com.dbhattarai.firm.publicsite.dto.HealthResponse.HealthServicesDto;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Minimal public gateway health check endpoint. Never exposes internal infrastructure details,
 * paths, key versions, or exception messages. Detailed checks live under admin-only
 * {@code /api/portal/system-status}.
 */
@RestController
public class HealthController {

    private static final String VERSION = "2.1.0-modern";

    private final JdbcTemplate jdbcTemplate;

    public HealthController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping("/health")
    public ResponseEntity<HealthResponse> health() {
        if (!isDatabaseHealthy()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(new HealthResponse(
                    "unhealthy",
                    Instant.now().toString(),
                    new HealthServicesDto("degraded", "degraded", "degraded", "degraded"),
                    VERSION));
        }
        return ResponseEntity.ok(new HealthResponse(
                "healthy",
                Instant.now().toString(),
                new HealthServicesDto("online", "online", "online", "online"),
                VERSION));
    }

    private boolean isDatabaseHealthy() {
        try {
            Integer result = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            return result != null && result == 1;
        } catch (Exception ex) {
            return false;
        }
    }
}
