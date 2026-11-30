package com.dbhattarai.firm.practice;

import com.dbhattarai.firm.portal.ClientDto;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * REST controller for Phase 3 practice operations: engagement tracker, client KYC,
 * ICAI UDIN registry, and encrypted document vault under {@code /api/portal/**}.
 */
@RestController
@RequestMapping("/api/portal")
public class PracticeController {

    private final PracticeService practiceService;
    private final DocumentVaultService documentVaultService;

    public PracticeController(
            PracticeService practiceService,
            DocumentVaultService documentVaultService) {
        this.practiceService = practiceService;
        this.documentVaultService = documentVaultService;
    }

    @GetMapping("/engagements")
    public ResponseEntity<List<EngagementDto>> listEngagements(Authentication authentication) {
        return ResponseEntity.ok(practiceService.getEngagementsForCurrentUser(authentication));
    }

    @PostMapping("/engagements")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<EngagementDto> createEngagement(
            @Valid @RequestBody CreateEngagementRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(practiceService.createEngagement(request));
    }

    @PatchMapping("/engagements/{id}/status")
    public ResponseEntity<EngagementDto> updateEngagementStatus(
            @PathVariable Long id,
            @Valid @RequestBody UpdateEngagementStatusRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(
                practiceService.updateEngagementStatus(id, request, authentication));
    }

    @PatchMapping("/clients/{id}/kyc")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ClientDto> updateClientKyc(
            @PathVariable Long id,
            @Valid @RequestBody UpdateClientKycRequest request) {
        return ResponseEntity.ok(practiceService.updateClientKyc(id, request));
    }

    @GetMapping("/udin")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<UdinDto>> listUdins() {
        return ResponseEntity.ok(practiceService.listUdins());
    }

    @PostMapping("/udin")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<UdinDto> registerUdin(
            @Valid @RequestBody RegisterUdinRequest request,
            Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(practiceService.registerUdin(request, authentication));
    }

    @GetMapping("/vault/documents")
    public ResponseEntity<List<VaultDocumentDto>> listDocuments(Authentication authentication) {
        return ResponseEntity.ok(documentVaultService.listDocuments(authentication));
    }

    @PostMapping(value = "/vault/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<VaultDocumentDto> uploadDocument(
            @RequestParam("clientId") Long clientId,
            @RequestParam(value = "engagementId", required = false) Long engagementId,
            @RequestParam("file") MultipartFile file,
            Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(documentVaultService.uploadDocument(clientId, engagementId, file, authentication));
    }

    @GetMapping("/vault/documents/{id}/download")
    public ResponseEntity<byte[]> downloadDocument(
            @PathVariable Long id,
            Authentication authentication) {
        DocumentVaultService.DownloadedVaultDocument downloaded =
                documentVaultService.downloadDocument(id, authentication);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(downloaded.contentType()));
        headers.setContentDisposition(
                ContentDisposition.attachment().filename(downloaded.filename()).build());
        headers.setContentLength(downloaded.bytes().length);
        return new ResponseEntity<>(downloaded.bytes(), headers, HttpStatus.OK);
    }
}
