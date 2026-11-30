package com.dbhattarai.firm.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.CredentialsExpiredException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.stereotype.Component;

/**
 * Records failed form-login attempts against the failure-only rate limiters,
 * logs {@code AUTH_LOGIN_FAILED} with username and IP HMAC, and routes expired temporary passwords.
 */
@Component
public class PortalAuthFailureHandler implements AuthenticationFailureHandler {

    private final RateLimitService rateLimitService;
    private final AuditService auditService;
    private final int userIpCapacity;
    private final int ipCapacity;
    private final long windowSeconds;

    public PortalAuthFailureHandler(
            RateLimitService rateLimitService,
            AuditService auditService,
            @Value("${app.rate-limit.auth.user-ip-capacity:5}") int userIpCapacity,
            @Value("${app.rate-limit.auth.ip-capacity:30}") int ipCapacity,
            @Value("${app.rate-limit.auth.window-seconds:900}") long windowSeconds) {
        this.rateLimitService = rateLimitService;
        this.auditService = auditService;
        this.userIpCapacity = userIpCapacity;
        this.ipCapacity = ipCapacity;
        this.windowSeconds = windowSeconds;
    }

    @Override
    public void onAuthenticationFailure(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException exception) throws IOException, ServletException {
        String rawUsername = request.getParameter("username");
        String normalizedUser = (rawUsername != null && !rawUsername.isBlank())
                ? rawUsername.trim().toLowerCase(Locale.ROOT)
                : "unknown";
        String clientIp = ClientIpResolver.resolveClientIp(request);

        rateLimitService.recordFailure(clientIp, AuthRateLimitFilter.LOGIN_IP_BUCKET, ipCapacity, windowSeconds);
        if (!"unknown".equals(normalizedUser)) {
            rateLimitService.recordFailure(
                    RateLimitService.userIpKey(normalizedUser, clientIp),
                    AuthRateLimitFilter.LOGIN_USER_IP_BUCKET,
                    userIpCapacity,
                    windowSeconds);
        }

        auditService.recordAs(
                normalizedUser,
                "",
                "AUTH_LOGIN_FAILED",
                "SESSION",
                normalizedUser,
                "FAILURE",
                exception.getClass().getSimpleName());

        if (exception instanceof CredentialsExpiredException) {
            response.sendRedirect("/portal/login?expired");
        } else {
            response.sendRedirect("/portal/login?error");
        }
    }
}
