package com.dbhattarai.firm.practice;

import com.dbhattarai.firm.billing.InvoiceDto;
import com.dbhattarai.firm.billing.InvoiceRepository;
import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import com.dbhattarai.firm.security.FirmUserDetails;
import java.util.List;
import java.util.Map;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Self-service portal controller for verified clients ({@code ROLE_CLIENT}) and admin
 * notification outbox management under {@code /api/portal/my/**} and {@code /api/portal/outbox/**}.
 */
@RestController
@RequestMapping("/api/portal")
public class ClientPortalController {

    private final EngagementRepository engagementRepository;
    private final UdinRepository udinRepository;
    private final InvoiceRepository invoiceRepository;
    private final UserRepository userRepository;
    private final DocumentVaultService documentVaultService;
    private final NotificationOutboxService outboxService;

    public ClientPortalController(
            EngagementRepository engagementRepository,
            UdinRepository udinRepository,
            InvoiceRepository invoiceRepository,
            UserRepository userRepository,
            DocumentVaultService documentVaultService,
            NotificationOutboxService outboxService) {
        this.engagementRepository = engagementRepository;
        this.udinRepository = udinRepository;
        this.invoiceRepository = invoiceRepository;
        this.userRepository = userRepository;
        this.documentVaultService = documentVaultService;
        this.outboxService = outboxService;
    }

    @GetMapping("/my/engagements")
    @PreAuthorize("hasRole('CLIENT')")
    @Transactional(readOnly = true)
    public ResponseEntity<List<EngagementDto>> myEngagements(Authentication authentication) {
        ClientIdentity identity = resolveClientIdentity(authentication);
        List<EngagementDto> list = engagementRepository
                .findByClientIdOrderByDueDateAscIdDesc(identity.clientId())
                .stream()
                .map(e -> EngagementDto.from(
                        e,
                        udinRepository.findByEngagementIdAndRevokedFalse(e.getId())
                                .map(UdinRecord::getUdin)
                                .orElse(null)))
                .toList();
        return ResponseEntity.ok(list);
    }

    @GetMapping("/my/invoices")
    @PreAuthorize("hasRole('CLIENT')")
    @Transactional(readOnly = true)
    public ResponseEntity<List<InvoiceDto>> myInvoices(Authentication authentication) {
        ClientIdentity identity = resolveClientIdentity(authentication);
        List<InvoiceDto> list = invoiceRepository
                .findByClientIdOrderByCreatedAtDescIdDesc(identity.clientId())
                .stream()
                .map(InvoiceDto::from)
                .toList();
        return ResponseEntity.ok(list);
    }

    @GetMapping("/my/documents")
    @PreAuthorize("hasRole('CLIENT')")
    public ResponseEntity<List<VaultDocumentDto>> myDocuments(Authentication authentication) {
        ClientIdentity identity = resolveClientIdentity(authentication);
        return ResponseEntity.ok(documentVaultService.listDocumentsForClientOwner(identity.clientId()));
    }

    @PostMapping(value = "/my/documents/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('CLIENT')")
    public ResponseEntity<VaultDocumentDto> uploadMyDocument(
            @RequestParam("file") MultipartFile file,
            Authentication authentication) {
        ClientIdentity identity = resolveClientIdentity(authentication);
        VaultDocumentDto dto = documentVaultService.uploadDocumentForClientOwner(
                identity.clientId(), identity.userId(), file);
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    @GetMapping("/my/documents/{id}/download")
    @PreAuthorize("hasRole('CLIENT')")
    public ResponseEntity<byte[]> downloadMyDocument(
            @PathVariable Long id,
            Authentication authentication) {
        ClientIdentity identity = resolveClientIdentity(authentication);
        DocumentVaultService.DownloadedVaultDocument doc =
                documentVaultService.downloadDocumentForClientOwner(id, identity.clientId());

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(doc.contentType()));
        headers.setContentDisposition(
                ContentDisposition.attachment().filename(doc.filename()).build());
        headers.setContentLength(doc.bytes().length);
        return new ResponseEntity<>(doc.bytes(), headers, HttpStatus.OK);
    }

    @GetMapping("/outbox")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<NotificationOutboxService.OutboxDto>> listOutbox() {
        return ResponseEntity.ok(outboxService.listRecent());
    }

    @PostMapping("/outbox/dispatch")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Map<String, Object>> dispatchOutbox() {
        int dispatched = outboxService.dispatchPending();
        return ResponseEntity.ok(Map.of("success", true, "dispatchedCount", dispatched));
    }

    private ClientIdentity resolveClientIdentity(Authentication authentication) {
        if (authentication == null) {
            throw new AccessDeniedException("Authentication required");
        }
        User user = (authentication.getPrincipal() instanceof FirmUserDetails details)
                ? userRepository.findById(details.getId()).orElse(null)
                : userRepository.findByUsername(authentication.getName()).orElse(null);
        if (user == null || user.getClientId() == null) {
            throw new AccessDeniedException("Client workspace is not linked to this user account");
        }
        return new ClientIdentity(user.getId(), user.getClientId());
    }

    private record ClientIdentity(Long userId, Long clientId) {}
}
