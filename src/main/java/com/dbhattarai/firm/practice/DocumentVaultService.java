package com.dbhattarai.firm.practice;

import com.dbhattarai.firm.portal.Client;
import com.dbhattarai.firm.portal.ClientRepository;
import com.dbhattarai.firm.portal.ResourceNotFoundException;
import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import com.dbhattarai.firm.security.AuditService;
import com.dbhattarai.firm.security.FirmUserDetails;
import com.dbhattarai.firm.security.PiiCryptoService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * Confidential client document vault enforcing MIME/magic-byte verification,
 * AES-256-GCM at-rest file encryption, Sec 44AA 8-year retention, and RBAC isolation.
 */
@Service
public class DocumentVaultService {

    private static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");
    private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(
            "application/pdf",
            "text/csv",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "image/png",
            "image/jpeg"
    );

    private final VaultDocumentRepository vaultDocumentRepository;
    private final ClientRepository clientRepository;
    private final EngagementRepository engagementRepository;
    private final UserRepository userRepository;
    private final PiiCryptoService piiCryptoService;
    private final AuditService auditService;
    private final MalwareScanner malwareScanner;
    private final Path storageDir;

    public DocumentVaultService(
            VaultDocumentRepository vaultDocumentRepository,
            ClientRepository clientRepository,
            EngagementRepository engagementRepository,
            UserRepository userRepository,
            PiiCryptoService piiCryptoService,
            AuditService auditService,
            MalwareScanner malwareScanner,
            @Value("${app.vault.storage-dir}") String storageDirPath) {
        this.vaultDocumentRepository = vaultDocumentRepository;
        this.clientRepository = clientRepository;
        this.engagementRepository = engagementRepository;
        this.userRepository = userRepository;
        this.piiCryptoService = piiCryptoService;
        this.auditService = auditService;
        this.malwareScanner = malwareScanner;
        this.storageDir = Path.of(storageDirPath).toAbsolutePath().normalize();
    }

    @Transactional(readOnly = true)
    public List<VaultDocumentDto> listDocuments(Authentication authentication) {
        Actor actor = resolveActor(authentication);
        List<VaultDocument> docs = actor.isAdmin()
                ? vaultDocumentRepository.findAllByOrderByCreatedAtDesc()
                : vaultDocumentRepository.findByEngagementAssignedToIdOrderByCreatedAtDesc(actor.userId());
        return docs.stream().map(VaultDocumentDto::from).toList();
    }

    @Transactional
    public VaultDocumentDto uploadDocument(
            Long clientId,
            Long engagementId,
            MultipartFile file,
            Authentication authentication) {
        Actor actor = resolveActor(authentication);
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Uploaded document file must not be empty");
        }

        Client client = clientRepository.findById(clientId)
                .orElseThrow(() -> new ResourceNotFoundException("Client not found: " + clientId));
        Engagement engagement = null;
        if (engagementId != null) {
            engagement = engagementRepository.findWithDetailsById(engagementId)
                    .orElseThrow(() -> new ResourceNotFoundException("Engagement not found: " + engagementId));
            if (!engagement.getClient().getId().equals(client.getId())) {
                throw new IllegalArgumentException("Engagement does not belong to specified client");
            }
            if (!actor.isAdmin() && !engagement.getAssignedTo().getId().equals(actor.userId())) {
                throw new AccessDeniedException("You are not assigned to this engagement");
            }
        } else if (!actor.isAdmin()) {
            throw new AccessDeniedException("Employees must associate vault uploads with an assigned engagement");
        }

        String rawContentType = file.getContentType() != null
                ? file.getContentType().toLowerCase(Locale.ROOT).split(";")[0].trim()
                : "";
        if (!ALLOWED_CONTENT_TYPES.contains(rawContentType)) {
            throw new IllegalArgumentException("Unsupported document MIME type: " + rawContentType);
        }

        byte[] rawBytes;
        try {
            rawBytes = file.getBytes();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read uploaded document bytes", ex);
        }

        validateMagicBytes(rawContentType, rawBytes);
        String safeFilename = sanitizeFilename(file.getOriginalFilename());
        malwareScanner.scanOrThrow(rawBytes, safeFilename);

        String storageKey = UUID.randomUUID() + ".enc";
        Path targetPath = storageDir.resolve(storageKey).normalize();
        if (!targetPath.startsWith(storageDir)) {
            throw new IllegalStateException("Invalid storage path resolution");
        }

        byte[] encryptedBytes = piiCryptoService.encryptVersionedBlob(rawBytes);
        try {
            Files.createDirectories(storageDir);
            Files.write(targetPath, encryptedBytes);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to write encrypted document to vault", ex);
        }

        User uploader = userRepository.findById(actor.userId())
                .orElseThrow(() -> new AccessDeniedException("Authenticated user not found"));

        VaultDocument entity = new VaultDocument();
        entity.setClient(client);
        entity.setEngagement(engagement);
        entity.setOriginalFilename(safeFilename);
        entity.setContentType(rawContentType);
        entity.setByteSize(rawBytes.length);
        entity.setSha256Checksum(PiiCryptoService.sha256Hex(rawBytes));
        entity.setStorageKey(storageKey);
        entity.setUploadedBy(uploader);
        entity.setRetentionUntil(LocalDate.now(IST_ZONE).plusYears(8));

        VaultDocument saved = vaultDocumentRepository.save(entity);
        auditService.record(
                "DOCUMENT_UPLOADED",
                "VAULT_DOCUMENT",
                String.valueOf(saved.getId()),
                "SUCCESS",
                "Uploaded encrypted file sha256=" + saved.getSha256Checksum());
        return VaultDocumentDto.from(saved);
    }

    @Transactional(readOnly = true)
    public DownloadedVaultDocument downloadDocument(Long documentId, Authentication authentication) {
        Actor actor = resolveActor(authentication);
        VaultDocument doc = vaultDocumentRepository.findWithDetailsById(documentId)
                .orElseThrow(() -> new ResourceNotFoundException("Document not found: " + documentId));

        if (!actor.isAdmin()) {
            Engagement engagement = doc.getEngagement();
            if (engagement == null
                    || engagement.getAssignedTo() == null
                    || !engagement.getAssignedTo().getId().equals(actor.userId())) {
                throw new AccessDeniedException("You are not authorized to download this document");
            }
        }

        Path storedPath = storageDir.resolve(doc.getStorageKey()).normalize();
        if (!storedPath.startsWith(storageDir) || !Files.exists(storedPath)) {
            throw new ResourceNotFoundException("Stored vault blob missing for document: " + documentId);
        }

        byte[] decryptedBytes;
        try {
            byte[] encryptedBytes = Files.readAllBytes(storedPath);
            decryptedBytes = piiCryptoService.decryptVersionedBlob(encryptedBytes);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read vault document", ex);
        }

        auditService.record(
                "DOCUMENT_DOWNLOADED",
                "VAULT_DOCUMENT",
                String.valueOf(doc.getId()),
                "SUCCESS",
                "Downloaded decrypted vault document");

        return new DownloadedVaultDocument(
                doc.getOriginalFilename(),
                doc.getContentType(),
                decryptedBytes);
    }

    @Transactional(readOnly = true)
    public List<VaultDocumentDto> listDocumentsForClientOwner(Long clientId) {
        return vaultDocumentRepository.findByClientIdOrderByCreatedAtDesc(clientId).stream()
                .map(VaultDocumentDto::from)
                .toList();
    }

    @Transactional
    public VaultDocumentDto uploadDocumentForClientOwner(
            Long clientId,
            Long uploaderUserId,
            MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Uploaded document file must not be empty");
        }
        Client client = clientRepository.findById(clientId)
                .orElseThrow(() -> new ResourceNotFoundException("Client not found: " + clientId));
        User uploader = userRepository.findById(uploaderUserId)
                .orElseThrow(() -> new AccessDeniedException("Authenticated user not found"));
        return persistEncryptedDocument(client, null, uploader, file);
    }

    @Transactional(readOnly = true)
    public DownloadedVaultDocument downloadDocumentForClientOwner(Long documentId, Long clientId) {
        VaultDocument doc = vaultDocumentRepository.findWithDetailsById(documentId)
                .orElseThrow(() -> new ResourceNotFoundException("Document not found: " + documentId));
        if (!doc.getClient().getId().equals(clientId)) {
            throw new AccessDeniedException("You are not authorized to access another client's document");
        }
        Path storedPath = storageDir.resolve(doc.getStorageKey()).normalize();
        if (!storedPath.startsWith(storageDir) || !Files.exists(storedPath)) {
            throw new ResourceNotFoundException("Stored vault blob missing for document: " + documentId);
        }
        byte[] decryptedBytes;
        try {
            decryptedBytes = piiCryptoService.decryptVersionedBlob(Files.readAllBytes(storedPath));
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read vault document", ex);
        }
        auditService.record(
                "CLIENT_DOCUMENT_DOWNLOADED",
                "VAULT_DOCUMENT",
                String.valueOf(doc.getId()),
                "SUCCESS",
                "Client owner downloaded vault document");
        return new DownloadedVaultDocument(doc.getOriginalFilename(), doc.getContentType(), decryptedBytes);
    }

    private VaultDocumentDto persistEncryptedDocument(
            Client client,
            Engagement engagement,
            User uploader,
            MultipartFile file) {
        String rawContentType = file.getContentType() != null
                ? file.getContentType().toLowerCase(Locale.ROOT).split(";")[0].trim()
                : "";
        if (!ALLOWED_CONTENT_TYPES.contains(rawContentType)) {
            throw new IllegalArgumentException("Unsupported document MIME type: " + rawContentType);
        }
        byte[] rawBytes;
        try {
            rawBytes = file.getBytes();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to read uploaded document bytes", ex);
        }
        validateMagicBytes(rawContentType, rawBytes);
        String safeFilename = sanitizeFilename(file.getOriginalFilename());
        malwareScanner.scanOrThrow(rawBytes, safeFilename);

        String storageKey = UUID.randomUUID() + ".enc";
        Path targetPath = storageDir.resolve(storageKey).normalize();
        if (!targetPath.startsWith(storageDir)) {
            throw new IllegalStateException("Invalid storage path resolution");
        }
        byte[] encryptedBytes = piiCryptoService.encryptVersionedBlob(rawBytes);
        try {
            Files.createDirectories(storageDir);
            Files.write(targetPath, encryptedBytes);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to write encrypted document to vault", ex);
        }
        VaultDocument entity = new VaultDocument();
        entity.setClient(client);
        entity.setEngagement(engagement);
        entity.setOriginalFilename(safeFilename);
        entity.setContentType(rawContentType);
        entity.setByteSize(rawBytes.length);
        entity.setSha256Checksum(PiiCryptoService.sha256Hex(rawBytes));
        entity.setStorageKey(storageKey);
        entity.setUploadedBy(uploader);
        entity.setRetentionUntil(LocalDate.now(IST_ZONE).plusYears(8));
        VaultDocument saved = vaultDocumentRepository.save(entity);
        auditService.record(
                "DOCUMENT_UPLOADED",
                "VAULT_DOCUMENT",
                String.valueOf(saved.getId()),
                "SUCCESS",
                "Uploaded encrypted file sha256=" + saved.getSha256Checksum());
        return VaultDocumentDto.from(saved);
    }

    private static void validateMagicBytes(String contentType, byte[] bytes) {
        if ("application/pdf".equals(contentType)) {
            if (bytes.length < 5
                    || bytes[0] != '%'
                    || bytes[1] != 'P'
                    || bytes[2] != 'D'
                    || bytes[3] != 'F'
                    || bytes[4] != '-') {
                throw new IllegalArgumentException("File content does not match PDF magic signature");
            }
            return;
        }
        if ("image/png".equals(contentType)) {
            if (bytes.length < 8
                    || (bytes[0] & 0xFF) != 0x89
                    || bytes[1] != 'P'
                    || bytes[2] != 'N'
                    || bytes[3] != 'G') {
                throw new IllegalArgumentException("File content does not match PNG magic signature");
            }
            return;
        }
        if ("image/jpeg".equals(contentType)) {
            if (bytes.length < 3
                    || (bytes[0] & 0xFF) != 0xFF
                    || (bytes[1] & 0xFF) != 0xD8
                    || (bytes[2] & 0xFF) != 0xFF) {
                throw new IllegalArgumentException("File content does not match JPEG magic signature");
            }
            return;
        }
        if ("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet".equals(contentType)) {
            if (bytes.length < 4 || bytes[0] != 'P' || bytes[1] != 'K') {
                throw new IllegalArgumentException("File content does not match XLSX archive signature");
            }
            return;
        }
        if ("text/csv".equals(contentType)) {
            if (bytes.length >= 2 && bytes[0] == 'M' && bytes[1] == 'Z') {
                throw new IllegalArgumentException("Executable content rejected in CSV upload");
            }
            for (int i = 0; i < Math.min(bytes.length, 512); i++) {
                int b = bytes[i] & 0xFF;
                if (b == 0) {
                    throw new IllegalArgumentException("Binary NUL bytes rejected in CSV upload");
                }
            }
        }
    }

    private static String sanitizeFilename(String rawName) {
        if (rawName == null || rawName.isBlank()) {
            return "document";
        }
        String baseName = Path.of(rawName.replace('\\', '/')).getFileName().toString();
        String lower = baseName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".exe") || lower.endsWith(".sh") || lower.endsWith(".bat")
                || lower.endsWith(".js") || lower.endsWith(".jsp") || lower.endsWith(".php")
                || lower.endsWith(".html") || lower.endsWith(".htm")) {
            throw new IllegalArgumentException("Dangerous executable/script file extension rejected");
        }
        String sanitized = baseName.replaceAll("[^A-Za-z0-9._-]", "_");
        if (sanitized.length() > 120) {
            sanitized = sanitized.substring(sanitized.length() - 120);
        }
        return sanitized.isBlank() ? "document" : sanitized;
    }

    private Actor resolveActor(Authentication authentication) {
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            throw new AccessDeniedException("Authentication required");
        }
        boolean isAdmin = authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
        boolean isEmployee = authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_EMPLOYEE".equals(a.getAuthority()));
        if (!isAdmin && !isEmployee) {
            throw new AccessDeniedException("Insufficient portal role");
        }
        Long userId = (authentication.getPrincipal() instanceof FirmUserDetails details)
                ? details.getId()
                : null;
        if (userId == null) {
            userId = userRepository.findByUsername(authentication.getName())
                    .map(User::getId)
                    .orElseThrow(() -> new AccessDeniedException("Authenticated user not found"));
        }
        return new Actor(userId, isAdmin);
    }

    public record DownloadedVaultDocument(String filename, String contentType, byte[] bytes) {}

    private record Actor(Long userId, boolean isAdmin) {}
}
