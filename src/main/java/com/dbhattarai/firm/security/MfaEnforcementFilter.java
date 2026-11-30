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
import java.time.Instant;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces immediate revocation for disabled users, session-version invalidation on credential/MFA
 * changes, mandatory temporary password rotation before MFA enrollment, and fail-closed TOTP MFA.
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
                revokeSession(session, response, uri, "/portal/login?disabled", "Account has been disabled.");
                return;
            }

            if (user != null && isSessionVersionStale(session, user)) {
                revokeSession(
                        session,
                        response,
                        uri,
                        "/portal/login?revoked",
                        "Session invalidated due to a credential or security change.");
                return;
            }

            if (user != null && user.isTempPasswordExpired(Instant.now())) {
                revokeSession(
                        session,
                        response,
                        uri,
                        "/portal/login?expired",
                        "Temporary password has expired. Ask an administrator to reset it.");
                return;
            }

            if (user != null && user.isMustChangePassword()) {
                boolean allowedChangePath = "/portal/change-password".equals(uri)
                        || "/api/portal/me/password".equals(uri);
                if (!allowedChangePath) {
                    if (uri.startsWith("/api/")) {
                        writeJsonError(
                                response,
                                HttpStatus.FORBIDDEN,
                                "You must change your temporary password before continuing.");
                        return;
                    }
                    if (uri.startsWith("/portal")) {
                        response.sendRedirect("/portal/change-password");
                        return;
                    }
                }
                filterChain.doFilter(request, response);
                return;
            }

            boolean sessionPending = session != null
                    && session.getAttribute(MfaAuthenticationSuccessHandler.MFA_PENDING_ATTR) != null;
            boolean sessionVerified = session != null
                    && Boolean.TRUE.equals(session.getAttribute(MfaAuthenticationSuccessHandler.MFA_VERIFIED_ATTR));

            boolean isStaff = isStaffUser(user, auth);
            boolean enrolled = user != null && user.isMfaEnabled();

            if (!enrolled && (isStaff || sessionPending)) {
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
            } else if ((enrolled || sessionPending) && !sessionVerified) {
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
            }
        }

        filterChain.doFilter(request, response);
    }

    private static boolean isSessionVersionStale(HttpSession session, User user) {
        Object versionAttr = session != null
                ? session.getAttribute(MfaAuthenticationSuccessHandler.SESSION_USER_VERSION_ATTR)
                : null;
        if (versionAttr instanceof Long sessionVersion) {
            return !Objects.equals(sessionVersion, user.getSessionVersion());
        }
        return user.getSessionVersion() > 1L;
    }

    private static void revokeSession(
            HttpSession session,
            HttpServletResponse response,
            String uri,
            String redirectLocation,
            String jsonMessage) throws IOException {
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        if (uri.startsWith("/api/")) {
            writeJsonError(response, HttpStatus.UNAUTHORIZED, jsonMessage);
        } else {
            response.sendRedirect(redirectLocation);
        }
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
