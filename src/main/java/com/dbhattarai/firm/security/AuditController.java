package com.dbhattarai.firm.security;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only endpoint to inspect and export immutable security audit events (no delete operations).
 */
@RestController
@RequestMapping("/api/portal/audit-events")
@PreAuthorize("hasRole('ADMIN')")
public class AuditController {

    private static final MediaType TEXT_CSV_UTF8 = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final AuditService auditService;

    public AuditController(AuditService auditService) {
        this.auditService = auditService;
    }

    @GetMapping
    public ResponseEntity<List<AuditService.AuditEventDto>> getRecentAuditEvents() {
        return ResponseEntity.ok(auditService.getRecentEvents());
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> exportAuditEventsCsv(
            @RequestParam(value = "from", required = false) String from,
            @RequestParam(value = "to", required = false) String to) {
        byte[] csv = auditService.exportEventsCsv(from, to);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(TEXT_CSV_UTF8);
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename("audit-events-export.csv")
                .build());
        return ResponseEntity.ok().headers(headers).body(csv);
    }
}
