package com.dbhattarai.firm.portal;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only operational health diagnostics endpoint under {@code /api/portal/system-status}.
 */
@RestController
@RequestMapping("/api/portal/system-status")
@PreAuthorize("hasRole('ADMIN')")
public class SystemStatusController {

    private final SystemStatusService systemStatusService;

    public SystemStatusController(SystemStatusService systemStatusService) {
        this.systemStatusService = systemStatusService;
    }

    @GetMapping
    public ResponseEntity<SystemStatusService.SystemStatusDto> getSystemStatus() {
        return ResponseEntity.ok(systemStatusService.getSystemStatus());
    }
}
