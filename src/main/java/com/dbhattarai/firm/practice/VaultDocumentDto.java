package com.dbhattarai.firm.practice;

import java.time.Instant;
import java.time.LocalDate;

public record VaultDocumentDto(
    Long id,
    Long clientId,
    String clientName,
    Long engagementId,
    String originalFilename,
    String contentType,
    long byteSize,
    String sha256Checksum,
    String uploadedByUsername,
    LocalDate retentionUntil,
    Instant createdAt
) {
    public static VaultDocumentDto from(VaultDocument doc) {
        return new VaultDocumentDto(
            doc.getId(),
            doc.getClient().getId(),
            doc.getClient().getName(),
            doc.getEngagement() != null ? doc.getEngagement().getId() : null,
            doc.getOriginalFilename(),
            doc.getContentType(),
            doc.getByteSize(),
            doc.getSha256Checksum(),
            doc.getUploadedBy().getUsername(),
            doc.getRetentionUntil(),
            doc.getCreatedAt()
        );
    }
}
