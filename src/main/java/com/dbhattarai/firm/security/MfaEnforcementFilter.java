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
 * Fail-closed TOTP MFA enforcement filter: whenever an authenticated user has {@code mfaEnabled = true},
 * every request to {@code /portal/**} and {@code /api/**} is blocked unless the HTTP session holds
 * positive confirmation ({@link MfaAuthenticationSuccessHandler#MFA_VERIFIED_ATTR}).
 */
public class MfaEnforcementFilter extends OncePerRequestFilter {

    private final UserRepository userRepository;

    public MfaEnforcementFilter(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri.equals("/portal/mfa")
                || uri.equals("/logout")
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
            HttpSession session = request.getSession(false);
            boolean sessionPending = session != null
                    && session.getAttribute(MfaAuthenticationSuccessHandler.MFA_PENDING_ATTR) != null;
            boolean sessionVerified = session != null
                    && Boolean.TRUE.equals(session.getAttribute(MfaAuthenticationSuccessHandler.MFA_VERIFIED_ATTR));

            boolean userRequiresMfa = sessionPending
                    || userRepository.findByUsername(auth.getName()).map(User::isMfaEnabled).orElse(false);

            if (userRequiresMfa && !sessionVerified) {
                String uri = request.getRequestURI();
                if (uri.startsWith("/api/")) {
                    response.setStatus(HttpStatus.FORBIDDEN.value());
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                    response.getWriter().write(
                            "{\"success\":false,\"error\":\"TOTP MFA verification required.\"}");
                    return;
                }
                if (uri.startsWith("/portal")) {
                    response.sendRedirect("/portal/mfa");
                    return;
                }
            }
        }

        filterChain.doFilter(request, response);
    }
}
