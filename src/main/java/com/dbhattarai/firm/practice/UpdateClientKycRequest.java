package com.dbhattarai.firm.practice;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateClientKycRequest(
    @Size(max = 40) String constitution,
    @Pattern(regexp = "^([A-Z]{5}[0-9]{4}[A-Z])?$", message = "Invalid PAN format") String pan,
    @Pattern(regexp = "^([0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z])?$", message = "Invalid GSTIN format") String gstin,
    @Pattern(regexp = "^([A-Z]{4}[0-9]{5}[A-Z])?$", message = "Invalid TAN format") String tan,
    @Size(max = 30) String cinLlpin,
    @Size(max = 60) String stateJurisdiction,
    @Size(max = 120) String authorizedSignatory
) {}
