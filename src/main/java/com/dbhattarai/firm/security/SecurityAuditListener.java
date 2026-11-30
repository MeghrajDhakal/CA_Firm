package com.dbhattarai.firm.security;

import java.util.stream.Collectors;
import org.springframework.context.event.EventListener;
import org.springframework.security.authentication.event.AbstractAuthenticationFailureEvent;
import org.springframework.security.authentication.event.AuthenticationSuccessEvent;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.stereotype.Component;

/**
 * Records authentication successes and failures into the immutable audit trail.
 */
@Component
public class SecurityAuditListener {

    private final AuditService auditService;

    public SecurityAuditListener(AuditService auditService) {
        this.auditService = auditService;
    }

    @EventListener
    public void onAuthSuccess(AuthenticationSuccessEvent event) {
        String username = event.getAuthentication().getName();
        String roles = event.getAuthentication().getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .collect(Collectors.joining(","));
        auditService.recordAs(
                username,
                roles,
                "LOGIN_SUCCESS",
                "SESSION",
                username,
                "SUCCESS",
                "Portal authentication succeeded");
    }

    @EventListener
    public void onAuthFailure(AbstractAuthenticationFailureEvent event) {
        String username = event.getAuthentication() != null ? event.getAuthentication().getName() : "unknown";
        auditService.recordAs(
                username,
                "",
                "LOGIN_FAILURE",
                "SESSION",
                username,
                "FAILURE",
                event.getException().getClass().getSimpleName());
    }
}
