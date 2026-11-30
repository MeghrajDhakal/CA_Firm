package com.dbhattarai.firm.portal;

/**
 * Staff user summary DTO excluding password hashes and TOTP secrets.
 */
public record StaffUserDto(
    Long id,
    String username,
    String fullName,
    String role,
    boolean enabled,
    boolean mfaEnabled,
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
            openTaskCount
        );
    }
}
