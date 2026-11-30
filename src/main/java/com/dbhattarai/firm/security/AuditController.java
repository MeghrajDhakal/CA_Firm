package com.dbhattarai.firm.security;

import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only endpoint to inspect immutable security audit events.
 */
@RestController
@RequestMapping("/api/portal/audit-events")
@PreAuthorize("hasRole('ADMIN')")
public class AuditController {

    private final AuditService auditService;

    public AuditController(AuditService auditService) {
        this.auditService = auditService;
    }

    @GetMapping
    public ResponseEntity<List<AuditService.AuditEventDto>> getRecentAuditEvents() {
        return ResponseEntity.ok(auditService.getRecentEvents());
    }
}
