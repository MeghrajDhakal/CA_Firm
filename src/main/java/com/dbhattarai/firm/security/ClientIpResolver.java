package com.dbhattarai.firm.security;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;

/**
 * Shared proxy-aware client IP resolution helper. Only trusts {@code CF-Connecting-IP} when
 * enabled and the immediate socket peer is a loopback or private proxy CIDR.
 */
final class ClientIpResolver {

    private ClientIpResolver() {
    }

    static String resolveClientIp(HttpServletRequest request, boolean trustCloudflareHeader) {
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
