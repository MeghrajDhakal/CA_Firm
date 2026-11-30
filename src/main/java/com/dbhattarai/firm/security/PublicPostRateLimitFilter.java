package com.dbhattarai.firm.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces per-IP rate limiting on public consultation POST endpoints and public AI assistant endpoints.
 * Resolves the real client IP via {@code request.getRemoteAddr()} (backed by Spring/Tomcat native
 * forwarded-header support behind Nginx) and optionally {@code CF-Connecting-IP} only when the
 * immediate peer is a loopback or private proxy address.
 */
public class PublicPostRateLimitFilter extends OncePerRequestFilter {

    private final RateLimitService rateLimitService;
    private final boolean trustCloudflareHeader;

    public PublicPostRateLimitFilter(RateLimitService rateLimitService) {
        this(rateLimitService, false);
    }

    public PublicPostRateLimitFilter(RateLimitService rateLimitService, boolean trustCloudflareHeader) {
        this.rateLimitService = rateLimitService;
        this.trustCloudflareHeader = trustCloudflareHeader;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String method = request.getMethod();
        String uri = request.getRequestURI();
        if ("POST".equalsIgnoreCase(method)
                && ("/api/consultations/book".equals(uri)
                    || "/api/consultations/quick-callback".equals(uri)
                    || "/api/assistant/ask".equals(uri))) {
            return false;
        }
        return !("GET".equalsIgnoreCase(method) && "/api/assistant/search".equals(uri));
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String clientIp = resolveClientIp(request);
        String bucket = request.getRequestURI().startsWith("/api/assistant/")
                ? "public-assistant"
                : "public-consultation-post";

        RateLimitService.RateLimitDecision decision = rateLimitService.tryConsume(clientIp, bucket);
        response.setHeader("X-RateLimit-Remaining", String.valueOf(decision.remaining()));

        if (!decision.allowed()) {
            response.setStatus(429);
            response.setHeader("Retry-After", String.valueOf(decision.retryAfterSeconds()));
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(
                    "{\"success\":false,\"error\":\"Too many requests. Please wait before submitting again.\"}");
            return;
        }

        filterChain.doFilter(request, response);
    }

    private String resolveClientIp(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        if (trustCloudflareHeader && isTrustedPrivateProxy(remoteAddr)) {
            String cfIp = request.getHeader("CF-Connecting-IP");
            if (cfIp != null && !cfIp.isBlank() && !cfIp.contains(",")) {
                return cfIp.trim();
            }
        }
        return remoteAddr != null ? remoteAddr : "unknown";
    }

    private static boolean isTrustedPrivateProxy(String ip) {
        if (ip == null || ip.isBlank()) {
            return false;
        }
        try {
            InetAddress addr = InetAddress.getByName(ip.trim());
            return addr.isLoopbackAddress() || addr.isSiteLocalAddress() || addr.isLinkLocalAddress();
        } catch (UnknownHostException ex) {
            return false;
        }
    }
}
