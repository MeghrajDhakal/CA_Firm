package com.dbhattarai.firm.security;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Single source of truth for resolving the effective client IP address across rate limiting
 * and audit logging after reverse-proxy / Tomcat remote-IP translation.
 */
public final class ClientIpResolver {

    private ClientIpResolver() {
    }

    public static String resolveClientIp(HttpServletRequest request) {
        if (request == null) {
            return "unknown";
        }
        String remoteAddr = request.getRemoteAddr();
        return (remoteAddr != null && !remoteAddr.isBlank()) ? remoteAddr.trim() : "unknown";
    }
}
