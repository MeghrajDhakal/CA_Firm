package com.dbhattarai.firm.portal;

import com.fasterxml.jackson.annotation.JsonAlias;

/**
 * Optional verification payload required when an administrator resets their own MFA.
 */
public record MfaResetRequest(
    @JsonAlias({"code", "recoveryCode"})
    String currentCode
) {
}
