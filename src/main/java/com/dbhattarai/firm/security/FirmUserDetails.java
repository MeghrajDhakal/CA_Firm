package com.dbhattarai.firm.security;

import com.dbhattarai.firm.portal.User;
import java.io.Serial;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * Spring Security {@link UserDetails} principal carrying firm user identity and role metadata.
 */
public class FirmUserDetails implements UserDetails {

    @Serial
    private static final long serialVersionUID = 1L;

    private final Long id;
    private final Long clientId;
    private final String username;
    private final String password;
    private final String role;
    private final String fullName;
    private final boolean enabled;
    private final boolean credentialsNonExpired;
    private final List<GrantedAuthority> authorities;

    public FirmUserDetails(User user) {
        this(
            user.getId(),
            user.getClientId(),
            user.getUsername(),
            user.getPasswordHash(),
            user.getRole(),
            user.getFullName(),
            user.isEnabled(),
            !user.isTempPasswordExpired(Instant.now())
        );
    }

    public FirmUserDetails(
        Long id,
        String username,
        String password,
        String role,
        String fullName,
        boolean enabled
    ) {
        this(id, null, username, password, role, fullName, enabled, true);
    }

    public FirmUserDetails(
        Long id,
        Long clientId,
        String username,
        String password,
        String role,
        String fullName,
        boolean enabled
    ) {
        this(id, clientId, username, password, role, fullName, enabled, true);
    }

    public FirmUserDetails(
        Long id,
        Long clientId,
        String username,
        String password,
        String role,
        String fullName,
        boolean enabled,
        boolean credentialsNonExpired
    ) {
        this.id = id;
        this.clientId = clientId;
        this.username = username;
        this.password = password;
        this.role = normalizeRole(role);
        this.fullName = fullName;
        this.enabled = enabled;
        this.credentialsNonExpired = credentialsNonExpired;
        this.authorities = List.of(new SimpleGrantedAuthority(this.role));
    }

    private static String normalizeRole(String rawRole) {
        if (rawRole == null || rawRole.isBlank()) {
            return "ROLE_EMPLOYEE";
        }
        String trimmed = rawRole.trim().toUpperCase();
        return trimmed.startsWith("ROLE_") ? trimmed : "ROLE_" + trimmed;
    }

    public Long getId() {
        return id;
    }

    public Long getClientId() {
        return clientId;
    }

    public String getRole() {
        return role;
    }

    public String getFullName() {
        return fullName;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return authorities;
    }

    @Override
    public String getPassword() {
        return password;
    }

    @Override
    public String getUsername() {
        return username;
    }

    @Override
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return credentialsNonExpired;
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }
}
