package com.dbhattarai.firm.security;

import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces immediate session revocation for disabled user accounts and fail-closed TOTP MFA
 * (both mandatory enrollment for {@code ROLE_ADMIN}/{@code ROLE_EMPLOYEE} and session verification).
 */
public class MfaEnforcementFilter extends OncePerRequestFilter {

    private final UserRepository userRepository;

    public MfaEnforcementFilter(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri.equals("/logout")
                || uri.equals("/portal/login")
                || uri.startsWith("/css/")
                || uri.startsWith("/js/")
                || uri.startsWith("/fonts/")
                || uri.startsWith("/assets/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
            String uri = request.getRequestURI();
            HttpSession session = request.getSession(false);
            User user = userRepository.findByUsernameIgnoreCase(auth.getName()).orElse(null);

            if (user != null && !user.isEnabled()) {
                if (session != null) {
                    session.invalidate();
                }
                SecurityContextHolder.clearContext();
                if (uri.startsWith("/api/")) {
                    writeJsonError(response, HttpStatus.UNAUTHORIZED, "Account has been disabled.");
                } else {
                    response.sendRedirect("/portal/login?disabled");
                }
                return;
            }

            boolean sessionPending = session != null
                    && session.getAttribute(MfaAuthenticationSuccessHandler.MFA_PENDING_ATTR) != null;
            boolean sessionVerified = session != null
                    && Boolean.TRUE.equals(session.getAttribute(MfaAuthenticationSuccessHandler.MFA_VERIFIED_ATTR));

            boolean isStaff = isStaffUser(user, auth);
            boolean enrolled = user != null && user.isMfaEnabled();

            if ((enrolled || sessionPending) && !sessionVerified) {
                if (!"/portal/mfa".equals(uri)) {
                    if (uri.startsWith("/api/")) {
                        writeJsonError(response, HttpStatus.FORBIDDEN, "TOTP MFA verification required.");
                        return;
                    }
                    if (uri.startsWith("/portal")) {
                        response.sendRedirect("/portal/mfa");
                        return;
                    }
                }
            } else if (isStaff && !enrolled) {
                boolean allowedEnrollmentPath = "/portal/mfa".equals(uri)
                        || "/api/portal/mfa/enroll".equals(uri)
                        || "/api/portal/mfa/confirm".equals(uri);
                if (!allowedEnrollmentPath) {
                    if (uri.startsWith("/api/")) {
                        writeJsonError(
                                response,
                                HttpStatus.FORBIDDEN,
                                "TOTP MFA enrollment is required before accessing portal resources.");
                        return;
                    }
                    if (uri.startsWith("/portal")) {
                        response.sendRedirect("/portal/mfa");
                        return;
                    }
                }
            }
        }

        filterChain.doFilter(request, response);
    }

    private static boolean isStaffUser(User user, Authentication auth) {
        if (user != null) {
            return "ROLE_ADMIN".equals(user.getRole()) || "ROLE_EMPLOYEE".equals(user.getRole());
        }
        return auth.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()) || "ROLE_EMPLOYEE".equals(a.getAuthority()));
    }

    private static void writeJsonError(HttpServletResponse response, HttpStatus status, String message)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        String escaped = message.replace("\\", "\\\\").replace("\"", "\\\"");
        response.getWriter().write("{\"success\":false,\"error\":\"" + escaped + "\"}");
    }
}
