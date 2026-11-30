package com.dbhattarai.firm.security;

import com.dbhattarai.firm.practice.NotificationOutboxService;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.stereotype.Component;

/**
 * Handles failed login attempts after {@link AuthRateLimitFilter} reserved the failure slot:
 * marks failure outcome (no double counting), audits {@code AUTH_LOGIN_FAILED}, tracks global
 * distributed guessing across IPs, emits once-per-window admin alerts, and routes error redirects.
 */
@Component
public class PortalAuthFailureHandler implements AuthenticationFailureHandler {

    private final RateLimitService rateLimitService;
    private final AuditService auditService;
    private final NotificationOutboxService notificationOutboxService;
    private final int usernameGlobalCapacity;
    private final long usernameGlobalWindowSeconds;

    public PortalAuthFailureHandler(
            RateLimitService rateLimitService,
            AuditService auditService,
            NotificationOutboxService notificationOutboxService,
            @Value("${app.rate-limit.auth.username-global-capacity:20}") int usernameGlobalCapacity,
            @Value("${app.rate-limit.auth.username-global-window-seconds:900}") long usernameGlobalWindowSeconds) {
        this.rateLimitService = rateLimitService;
        this.auditService = auditService;
        this.notificationOutboxService = notificationOutboxService;
        this.usernameGlobalCapacity = usernameGlobalCapacity;
        this.usernameGlobalWindowSeconds = usernameGlobalWindowSeconds;
    }

    @Override
    public void onAuthenticationFailure(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException exception) throws IOException, ServletException {
        request.setAttribute(AuthRateLimitFilter.AUTH_OUTCOME_ATTR, AuthRateLimitFilter.AUTH_OUTCOME_FAILURE);

        String rawUsername = request.getParameter("username");
        String normalizedUser = (rawUsername != null && !rawUsername.isBlank())
                ? RateLimitService.normalizeUser(rawUsername)
                : "unknown";

        auditService.recordAs(
                normalizedUser,
                "",
                "AUTH_LOGIN_FAILED",
                "SESSION",
                normalizedUser,
                "FAILURE",
                exception.getClass().getSimpleName());

        if (!"unknown".equals(normalizedUser)) {
            RateLimitService.GlobalFailureState globalState = rateLimitService.recordGlobalFailure(
                    normalizedUser,
                    AuthRateLimitFilter.LOGIN_USER_GLOBAL_BUCKET,
                    usernameGlobalCapacity,
                    usernameGlobalWindowSeconds);
            if (globalState.shouldEmitAlert()) {
                auditService.recordAs(
                        normalizedUser,
                        "",
                        "AUTH_DISTRIBUTED_GUESSING_SUSPECTED",
                        "USER",
                        normalizedUser,
                        "ALERT",
                        "Exceeded " + usernameGlobalCapacity + " failed logins across IPs in "
                                + usernameGlobalWindowSeconds + "s");
                notificationOutboxService.enqueueSecurityAlert(normalizedUser);
            }
        }

        if (exception instanceof CredentialsExpiredException) {
            response.sendRedirect("/portal/login?expired");
        } else {
            response.sendRedirect("/portal/login?error");
        }
    }
}
