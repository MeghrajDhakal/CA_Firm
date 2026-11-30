package com.dbhattarai.firm.practice;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Instant;

public record UdinDto(
    Long id,
    String udin,
    Long engagementId,
    String engagementTitle,
    Long clientId,
    String clientName,
    String partnerMembershipNo,
    String documentType,
    String documentDescription,
    Instant generatedAtIst,
    String signedByUsername,
    boolean revoked
) {
    public static UdinDto from(UdinRecord r) {
        return new UdinDto(
            r.getId(),
            r.getUdin(),
            r.getEngagement().getId(),
            r.getEngagement().getTitle(),
            r.getClient().getId(),
            r.getClient().getName(),
            r.getPartnerMembershipNo(),
            r.getDocumentType(),
            r.getDocumentDescription(),
            r.getGeneratedAtIst(),
            r.getSignedBy().getUsername(),
            r.isRevoked()
        );
    }
}
