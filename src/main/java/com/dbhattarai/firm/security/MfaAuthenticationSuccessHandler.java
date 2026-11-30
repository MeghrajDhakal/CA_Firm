package com.dbhattarai.firm.security;

import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.Instant;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

/**
 * Handles post-login routing: signals rate-limit success refund/reset, records last sign-in
 * timestamp, binds session version, and routes enrolled accounts through TOTP MFA BEFORE any
 * pending temporary-password rotation while routing un-enrolled temp-password accounts to change
 * their password first before enrolling MFA.
 */
@Component
public class MfaAuthenticationSuccessHandler extends SavedRequestAwareAuthenticationSuccessHandler {

    public static final String MFA_PENDING_ATTR = "MFA_PENDING_USER_ID";
    public static final String MFA_VERIFIED_ATTR = "MFA_VERIFIED";
    public static final String SESSION_USER_VERSION_ATTR = "SESSION_USER_VERSION";

    private final UserRepository userRepository;

    public MfaAuthenticationSuccessHandler(UserRepository userRepository) {
        this.userRepository = userRepository;
        setDefaultTargetUrl("/portal");
    }

    @Override
    public void onAuthenticationSuccess(
            HttpServletRequest request,
            HttpServletResponse response,
            Authentication authentication) throws ServletException, IOException {
        request.setAttribute(AuthRateLimitFilter.AUTH_OUTCOME_ATTR, AuthRateLimitFilter.AUTH_OUTCOME_SUCCESS);

        User user = userRepository.findByUsernameIgnoreCase(authentication.getName()).orElse(null);
        HttpSession session = request.getSession(true);
        if (user != null) {
            user.setLastLoginAt(Instant.now());
            user = userRepository.save(user);
            session.setAttribute(SESSION_USER_VERSION_ATTR, user.getSessionVersion());
        }

        boolean isStaff = user != null
                && ("ROLE_ADMIN".equals(user.getRole()) || "ROLE_EMPLOYEE".equals(user.getRole()));
        boolean enrolled = user != null && user.isMfaEnabled();
        boolean mustChange = user != null && user.isMustChangePassword();

        // Already MFA-enrolled users MUST verify MFA before changing a temporary password
        if (enrolled) {
            session.removeAttribute(MFA_VERIFIED_ATTR);
            session.setAttribute(MFA_PENDING_ATTR, user.getId());
            getRedirectStrategy().sendRedirect(request, response, "/portal/mfa");
            return;
        }

        // Brand-new / un-enrolled accounts replace their temporary password before enrolling MFA
        if (mustChange) {
            session.removeAttribute(MFA_VERIFIED_ATTR);
            session.removeAttribute(MFA_PENDING_ATTR);
            getRedirectStrategy().sendRedirect(request, response, "/portal/change-password");
            return;
        }

        if (isStaff) {
            session.removeAttribute(MFA_VERIFIED_ATTR);
            session.setAttribute(MFA_PENDING_ATTR, user.getId());
            getRedirectStrategy().sendRedirect(request, response, "/portal/mfa");
            return;
        }

        session.removeAttribute(MFA_PENDING_ATTR);
        session.setAttribute(MFA_VERIFIED_ATTR, Boolean.TRUE);
        super.onAuthenticationSuccess(request, response, authentication);
    }
}
