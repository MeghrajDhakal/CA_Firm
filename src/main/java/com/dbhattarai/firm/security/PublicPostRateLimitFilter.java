package com.dbhattarai.firm.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces per-IP rate limiting on public consultation POST endpoints and public AI assistant endpoints.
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
        String clientIp = ClientIpResolver.resolveClientIp(request, trustCloudflareHeader);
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
}
