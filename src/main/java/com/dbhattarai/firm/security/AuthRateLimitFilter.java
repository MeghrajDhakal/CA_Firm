package com.dbhattarai.firm.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces per-IP and per-username rate limiting (temporary lockout with HTTP 429 + Retry-After)
 * on {@code POST /portal/login} and {@code POST /portal/mfa}.
 */
public class AuthRateLimitFilter extends OncePerRequestFilter {

    private final RateLimitService rateLimitService;
    private final AuditService auditService;
    private final boolean trustCloudflareHeader;
    private final int authCapacity;
    private final long authWindowSeconds;

    public AuthRateLimitFilter(
            RateLimitService rateLimitService,
            AuditService auditService,
            boolean trustCloudflareHeader,
            int authCapacity,
            long authWindowSeconds) {
        this.rateLimitService = rateLimitService;
        this.auditService = auditService;
        this.trustCloudflareHeader = trustCloudflareHeader;
        this.authCapacity = authCapacity;
        this.authWindowSeconds = authWindowSeconds;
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
        String prefix = "/portal/mfa".equals(uri) ? "auth-mfa" : "auth-login";
        String clientIp = ClientIpResolver.resolveClientIp(request, trustCloudflareHeader);

        RateLimitService.RateLimitDecision ipDecision = rateLimitService.tryConsume(
                clientIp, prefix + "-ip", authCapacity, authWindowSeconds);

        String username = resolveUsername(request, uri);
        RateLimitService.RateLimitDecision userDecision = (username != null && !username.isBlank())
                ? rateLimitService.tryConsume(
                        username.trim().toLowerCase(Locale.ROOT),
                        prefix + "-user",
                        authCapacity,
                        authWindowSeconds)
                : new RateLimitService.RateLimitDecision(true, authCapacity, 1);

        if (!ipDecision.allowed() || !userDecision.allowed()) {
            long retryAfter = Math.max(ipDecision.retryAfterSeconds(), userDecision.retryAfterSeconds());
            auditService.recordAs(
                    username != null ? username : "anonymous",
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
                    "{\"success\":false,\"error\":\"Too many authentication attempts. Temporary lockout active.\"}");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private static String resolveUsername(HttpServletRequest request, String uri) {
        if ("/portal/login".equals(uri)) {
            return request.getParameter("username");
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
            return auth.getName();
        }
        return null;
    }
}
