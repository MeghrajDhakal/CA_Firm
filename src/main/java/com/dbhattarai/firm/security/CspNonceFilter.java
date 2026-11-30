package com.dbhattarai.firm.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.Base64;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Generates a 128-bit cryptographic CSP nonce per request and enforces strict self-hosted
 * Content-Security-Policy without {@code unsafe-inline} scripts or third-party Google Fonts.
 */
public class CspNonceFilter extends OncePerRequestFilter {

    public static final String CSP_NONCE_ATTR = "cspNonce";

    private final SecureRandom secureRandom = new SecureRandom();

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        byte[] nonceBytes = new byte[16];
        secureRandom.nextBytes(nonceBytes);
        String nonce = Base64.getEncoder().encodeToString(nonceBytes);
        request.setAttribute(CSP_NONCE_ATTR, nonce);

        String csp = "default-src 'self'; "
                + "script-src 'self' 'nonce-" + nonce + "'; "
                + "style-src 'self' 'unsafe-inline'; "
                + "font-src 'self'; "
                + "img-src 'self' data:; "
                + "connect-src 'self'; "
                + "frame-ancestors 'self'; "
                + "base-uri 'self'; "
                + "form-action 'self'; "
                + "object-src 'none'";
        response.setHeader("Content-Security-Policy", csp);

        filterChain.doFilter(request, response);
    }
}
