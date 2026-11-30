package com.dbhattarai.firm.portal;

import java.time.Instant;

/**
 * Client record DTO returned by {@code /api/portal/clients}.
 */
public record ClientDto(
    Long id,
    String name,
    String pan,
    String gstin,
    String phone,
    String email,
    String officeHub,
    String constitution,
    String tan,
    String cinLlpin,
    String stateJurisdiction,
    String authorizedSignatory,
    Instant createdAt
) {

    public static ClientDto from(Client client) {
        return new ClientDto(
            client.getId(),
            client.getName(),
            client.getPan(),
            client.getGstin(),
            client.getPhone(),
            client.getEmail(),
            client.getOfficeHub(),
            client.getConstitution(),
            client.getTan(),
            client.getCinLlpin(),
            client.getStateJurisdiction(),
            client.getAuthorizedSignatory(),
            client.getCreatedAt()
        );
    }
}
