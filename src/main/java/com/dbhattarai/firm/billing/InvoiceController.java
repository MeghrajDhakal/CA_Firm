package com.dbhattarai.firm.billing;

import com.dbhattarai.firm.security.AuditService;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only REST controller for invoice management and Excel/CSV exports under {@code /api/billing/**}.
 */
@RestController
@RequestMapping("/api/billing")
@PreAuthorize("hasRole('ADMIN')")
public class InvoiceController {

    private static final MediaType XLSX_MEDIA_TYPE = MediaType.parseMediaType(
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    );
    private static final MediaType CSV_MEDIA_TYPE = new MediaType("text", "csv", StandardCharsets.UTF_8);

    private final InvoiceService invoiceService;
    private final InvoiceExportService invoiceExportService;
    private final AuditService auditService;

    public InvoiceController(
        InvoiceService invoiceService,
        InvoiceExportService invoiceExportService,
        AuditService auditService
    ) {
        this.invoiceService = invoiceService;
        this.invoiceExportService = invoiceExportService;
        this.auditService = auditService;
    }

    @GetMapping("/invoices")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<InvoiceDto>> listInvoices() {
        return ResponseEntity.ok(invoiceService.getAllInvoices());
    }

    @GetMapping("/invoices/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<InvoiceDto> getInvoice(@PathVariable Long id) {
        return ResponseEntity.ok(invoiceService.getInvoiceById(id));
    }

    @PostMapping("/invoices")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<InvoiceDto> createInvoice(
        @Valid @RequestBody CreateInvoiceRequest request,
        Authentication authentication
    ) {
        InvoiceDto created = invoiceService.createInvoice(request, authentication);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/invoices/{id}/export-xlsx")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<byte[]> exportInvoiceXlsx(@PathVariable Long id) {
        InvoiceDto invoice = invoiceService.getInvoiceById(id);
        byte[] payload = invoiceExportService.exportInvoiceXlsx(id);
        auditService.record("INVOICE_EXPORTED_XLSX", "INVOICE", invoice.invoiceNumber(), "SUCCESS", "Exported XLSX");
        String filename = "invoice-" + sanitizeFilenamePart(invoice.invoiceNumber()) + ".xlsx";

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(XLSX_MEDIA_TYPE);
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
        headers.setContentLength(payload.length);

        return new ResponseEntity<>(payload, headers, HttpStatus.OK);
    }

    @GetMapping("/invoices/export-csv")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<byte[]> exportAllInvoicesCsv() {
        byte[] payload = invoiceExportService.exportInvoicesCsv(null);
        auditService.record("INVOICE_EXPORTED_CSV", "INVOICE", "all", "SUCCESS", "Exported all invoices CSV");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(CSV_MEDIA_TYPE);
        headers.setContentDisposition(ContentDisposition.attachment().filename("invoices.csv").build());
        headers.setContentLength(payload.length);

        return new ResponseEntity<>(payload, headers, HttpStatus.OK);
    }

    @GetMapping("/invoices/{id}/export-csv")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<byte[]> exportSingleInvoiceCsv(@PathVariable Long id) {
        InvoiceDto invoice = invoiceService.getInvoiceById(id);
        byte[] payload = invoiceExportService.exportInvoicesCsv(id);
        auditService.record("INVOICE_EXPORTED_CSV", "INVOICE", invoice.invoiceNumber(), "SUCCESS", "Exported CSV");
        String filename = "invoice-" + sanitizeFilenamePart(invoice.invoiceNumber()) + ".csv";

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(CSV_MEDIA_TYPE);
        headers.setContentDisposition(ContentDisposition.attachment().filename(filename).build());
        headers.setContentLength(payload.length);

        return new ResponseEntity<>(payload, headers, HttpStatus.OK);
    }

    private static String sanitizeFilenamePart(String raw) {
        if (raw == null || raw.isBlank()) {
            return "document";
        }
        String sanitized = raw.replaceAll("[^A-Za-z0-9._-]", "-");
        return sanitized.isBlank() ? "document" : sanitized;
    }
}
