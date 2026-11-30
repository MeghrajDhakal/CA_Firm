package com.dbhattarai.firm.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Atomic reserve-and-refund rate limiter for {@code POST /portal/login} and {@code POST /portal/mfa}.
 * <p>
 * Reserves slots under both {@code (username, IP)} and {@code IP} before authentication proceeds,
 * refunds/resets cleanly on success or unexpected/aborted exits (never leaking reservations), and
 * leaves failures consumed. Also applies progressive virtual-thread backoff when a username exceeds
 * the global distributed-guessing threshold across IPs without locking out the username.
 */
public class AuthRateLimitFilter extends OncePerRequestFilter {

    public static final String LOGIN_USER_IP_BUCKET = "auth-login-user-ip";
    public static final String LOGIN_IP_BUCKET = "auth-login-ip";
    public static final String LOGIN_USER_GLOBAL_BUCKET = "auth-login-user-global";
    public static final String MFA_USER_IP_BUCKET = "auth-mfa-user-ip";
    public static final String MFA_IP_BUCKET = "auth-mfa-ip";

    public static final String AUTH_OUTCOME_ATTR = "AUTH_RATE_LIMIT_OUTCOME";
    public static final String AUTH_OUTCOME_SUCCESS = "SUCCESS";
    public static final String AUTH_OUTCOME_FAILURE = "FAILURE";

    private final RateLimitService rateLimitService;
    private final AuditService auditService;
    private final int userIpCapacity;
    private final int ipCapacity;
    private final long windowSeconds;
    private final int usernameGlobalCapacity;
    private final long usernameGlobalWindowSeconds;
    private final long usernameGlobalMaxDelayMs;

    public AuthRateLimitFilter(
            RateLimitService rateLimitService,
            AuditService auditService,
            int userIpCapacity,
            int ipCapacity,
            long windowSeconds,
            int usernameGlobalCapacity,
            long usernameGlobalWindowSeconds,
            long usernameGlobalMaxDelayMs) {
        this.rateLimitService = rateLimitService;
        this.auditService = auditService;
        this.userIpCapacity = userIpCapacity;
        this.ipCapacity = ipCapacity;
        this.windowSeconds = windowSeconds;
        this.usernameGlobalCapacity = usernameGlobalCapacity;
        this.usernameGlobalWindowSeconds = usernameGlobalWindowSeconds;
        this.usernameGlobalMaxDelayMs = Math.max(0L, usernameGlobalMaxDelayMs);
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
        String rawUsername = resolveUsername(request, isMfa);
        String cleanUser = (rawUsername != null && !rawUsername.isBlank())
                ? RateLimitService.normalizeUser(rawUsername)
                : null;
        String userIpKey = cleanUser != null ? RateLimitService.userIpKey(cleanUser, clientIp) : null;

        boolean userIpReserved = false;
        boolean ipReserved = false;
        try {
            if (userIpKey != null) {
                RateLimitService.RateLimitDecision userIpDecision = rateLimitService.tryReserve(
                        userIpKey, userIpBucket, userIpCapacity, windowSeconds);
                if (!userIpDecision.allowed()) {
                    rejectRateLimited(response, cleanUser, uri, userIpDecision.retryAfterSeconds());
                    return;
                }
                userIpReserved = true;
            }

            RateLimitService.RateLimitDecision ipDecision = rateLimitService.tryReserve(
                    clientIp, ipBucket, ipCapacity, windowSeconds);
            if (!ipDecision.allowed()) {
                if (userIpReserved) {
                    rateLimitService.refund(userIpKey, userIpBucket, windowSeconds);
                    userIpReserved = false;
                }
                rejectRateLimited(
                        response,
                        cleanUser != null ? cleanUser : "anonymous",
                        uri,
                        ipDecision.retryAfterSeconds());
                return;
            }
            ipReserved = true;

            if (!isMfa && cleanUser != null && usernameGlobalMaxDelayMs > 0) {
                int globalFailures = rateLimitService.getCurrentCount(
                        cleanUser, LOGIN_USER_GLOBAL_BUCKET, usernameGlobalWindowSeconds);
                if (globalFailures > usernameGlobalCapacity) {
                    int excess = globalFailures - usernameGlobalCapacity;
                    long delayMs = Math.min(usernameGlobalMaxDelayMs, Math.max(250L, excess * 500L));
                    sleepVirtualThreadFriendly(delayMs);
                }
            }

            filterChain.doFilter(request, response);
        } finally {
            Object outcome = request.getAttribute(AUTH_OUTCOME_ATTR);
            if (AUTH_OUTCOME_SUCCESS.equals(outcome)) {
                if (userIpKey != null) {
                    rateLimitService.reset(userIpKey, userIpBucket);
                }
                if (ipReserved) {
                    rateLimitService.refund(clientIp, ipBucket, windowSeconds);
                }
            } else if (!AUTH_OUTCOME_FAILURE.equals(outcome)) {
                // Refund reservations if request aborted (e.g., CSRF failure or unexpected exception)
                if (userIpReserved) {
                    rateLimitService.refund(userIpKey, userIpBucket, windowSeconds);
                }
                if (ipReserved) {
                    rateLimitService.refund(clientIp, ipBucket, windowSeconds);
                }
            }
        }
    }

    private void rejectRateLimited(
            HttpServletResponse response,
            String actorName,
            String uri,
            long retryAfter) throws IOException {
        auditService.recordAs(
                actorName,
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
    }

    private static void sleepVirtualThreadFriendly(long delayMs) {
        try {
            Thread.sleep(Duration.ofMillis(delayMs));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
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
