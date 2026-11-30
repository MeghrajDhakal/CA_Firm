package com.dbhattarai.firm.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces failure-only lockouts (HTTP 429 + Retry-After) on {@code POST /portal/login}
 * and {@code POST /portal/mfa} keyed by {@code (username, IP)} and by {@code IP} spray threshold.
 * Successful attempts do not consume budget.
 */
public class AuthRateLimitFilter extends OncePerRequestFilter {

    public static final String LOGIN_USER_IP_BUCKET = "auth-login-user-ip";
    public static final String LOGIN_IP_BUCKET = "auth-login-ip";
    public static final String MFA_USER_IP_BUCKET = "auth-mfa-user-ip";
    public static final String MFA_IP_BUCKET = "auth-mfa-ip";

    private final RateLimitService rateLimitService;
    private final AuditService auditService;
    private final int userIpCapacity;
    private final int ipCapacity;
    private final long windowSeconds;

    public AuthRateLimitFilter(
            RateLimitService rateLimitService,
            AuditService auditService,
            int userIpCapacity,
            int ipCapacity,
            long windowSeconds) {
        this.rateLimitService = rateLimitService;
        this.auditService = auditService;
        this.userIpCapacity = userIpCapacity;
        this.ipCapacity = ipCapacity;
        this.windowSeconds = windowSeconds;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String uri = request.getRequestURI();
        return !("/portal/login".equals(uri) || "/portal/mfa".equals(uri));
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String uri = request.getRequestURI();
        boolean isMfa = "/portal/mfa".equals(uri);
        String userIpBucket = isMfa ? MFA_USER_IP_BUCKET : LOGIN_USER_IP_BUCKET;
        String ipBucket = isMfa ? MFA_IP_BUCKET : LOGIN_IP_BUCKET;

        String clientIp = ClientIpResolver.resolveClientIp(request);
        String username = resolveUsername(request, isMfa);

        RateLimitService.RateLimitDecision ipDecision = rateLimitService.checkStatus(
                clientIp, ipBucket, ipCapacity, windowSeconds);
        RateLimitService.RateLimitDecision userIpDecision = (username != null && !username.isBlank())
                ? rateLimitService.checkStatus(
                        RateLimitService.userIpKey(username, clientIp),
                        userIpBucket,
                        userIpCapacity,
                        windowSeconds)
                : new RateLimitService.RateLimitDecision(true, userIpCapacity, 1L);

        if (!ipDecision.allowed() || !userIpDecision.allowed()) {
            long retryAfter = Math.max(ipDecision.retryAfterSeconds(), userIpDecision.retryAfterSeconds());
            auditService.recordAs(
                    username != null && !username.isBlank() ? username.trim() : "anonymous",
                    "",
                    "AUTH_RATE_LIMITED",
                    "SESSION",
                    uri,
                    "BLOCKED",
                    "Locked out for " + retryAfter + "s");
            response.setStatus(429);
            response.setHeader("Retry-After", String.valueOf(retryAfter));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(
                    "{\"success\":false,\"error\":\"Too many failed authentication attempts. Temporary lockout active.\"}");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private static String resolveUsername(HttpServletRequest request, boolean isMfa) {
        if (!isMfa) {
            return request.getParameter("username");
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
            return auth.getName();
        }
        return null;
    }
}
