package com.dbhattarai.firm.security;

import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

/**
 * Handles post-login routing: binds session version, resets the {@code (username, IP)} failure
 * limiter, forces temporary-password rotation before MFA enrollment, and enforces TOTP MFA for
 * staff accounts.
 */
@Component
public class MfaAuthenticationSuccessHandler extends SavedRequestAwareAuthenticationSuccessHandler {

    public static final String MFA_PENDING_ATTR = "MFA_PENDING_USER_ID";
    public static final String MFA_VERIFIED_ATTR = "MFA_VERIFIED";
    public static final String SESSION_USER_VERSION_ATTR = "SESSION_USER_VERSION";

    private final UserRepository userRepository;
    private final RateLimitService rateLimitService;

    public MfaAuthenticationSuccessHandler(UserRepository userRepository, RateLimitService rateLimitService) {
        this.userRepository = userRepository;
        this.rateLimitService = rateLimitService;
        setDefaultTargetUrl("/portal");
    }

    @Override
    public void onAuthenticationSuccess(
            HttpServletRequest request,
            HttpServletResponse response,
            Authentication authentication) throws ServletException, IOException {
        String clientIp = ClientIpResolver.resolveClientIp(request);
        rateLimitService.reset(
                RateLimitService.userIpKey(authentication.getName(), clientIp),
                AuthRateLimitFilter.LOGIN_USER_IP_BUCKET);

        User user = userRepository.findByUsernameIgnoreCase(authentication.getName()).orElse(null);
        HttpSession session = request.getSession(true);
        if (user != null) {
            session.setAttribute(SESSION_USER_VERSION_ATTR, user.getSessionVersion());
        }

        if (user != null && user.isMustChangePassword()) {
            session.removeAttribute(MFA_VERIFIED_ATTR);
            session.setAttribute(MFA_PENDING_ATTR, user.getId());
            getRedirectStrategy().sendRedirect(request, response, "/portal/change-password");
            return;
        }

        boolean isStaff = user != null
                && ("ROLE_ADMIN".equals(user.getRole()) || "ROLE_EMPLOYEE".equals(user.getRole()));
        boolean mfaRequired = user != null && (user.isMfaEnabled() || isStaff);

        if (mfaRequired) {
            Long userId = (authentication.getPrincipal() instanceof FirmUserDetails details)
                    ? details.getId()
                    : user.getId();
            session.removeAttribute(MFA_VERIFIED_ATTR);
            session.setAttribute(MFA_PENDING_ATTR, userId);
            getRedirectStrategy().sendRedirect(request, response, "/portal/mfa");
            return;
        }

        session.removeAttribute(MFA_PENDING_ATTR);
        session.setAttribute(MFA_VERIFIED_ATTR, Boolean.TRUE);
        super.onAuthenticationSuccess(request, response, authentication);
    }
}
