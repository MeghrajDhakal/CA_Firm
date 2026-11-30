package com.dbhattarai.firm.portal;

import java.time.Instant;

/**
 * Staff user summary DTO excluding password hashes, TOTP secrets, and recovery codes.
 */
public record StaffUserDto(
    Long id,
    String username,
    String fullName,
    String role,
    boolean enabled,
    boolean mfaEnabled,
    boolean mustChangePassword,
    boolean neverSignedIn,
    Instant lastLoginAt,
    Instant tempPasswordExpiresAt,
    Instant mfaEnrollmentExpiresAt,
    long openTaskCount
) {
    public static StaffUserDto from(User user, long openTaskCount) {
        return new StaffUserDto(
            user.getId(),
            user.getUsername(),
            user.getFullName(),
            user.getRole(),
            user.isEnabled(),
            user.isMfaEnabled(),
            user.isMustChangePassword(),
            user.isNeverSignedIn(),
            user.getLastLoginAt(),
            user.getTempPasswordExpiresAt(),
            user.getMfaEnrollmentExpiresAt(),
            openTaskCount
        );
    }
}
