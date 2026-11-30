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
 * Enforces TOTP MFA transition on portal login: sets positive {@link #MFA_VERIFIED_ATTR}
 * only when MFA is not enabled on the account, or redirects MFA-enrolled users to {@code /portal/mfa}.
 */
@Component
public class MfaAuthenticationSuccessHandler extends SavedRequestAwareAuthenticationSuccessHandler {

    public static final String MFA_PENDING_ATTR = "MFA_PENDING_USER_ID";
    public static final String MFA_VERIFIED_ATTR = "MFA_VERIFIED";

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
        boolean mfaRequired = userRepository.findByUsername(authentication.getName())
                .map(User::isMfaEnabled)
                .orElse(false);

        HttpSession session = request.getSession(true);
        if (mfaRequired) {
            Long userId = (authentication.getPrincipal() instanceof FirmUserDetails details)
                    ? details.getId()
                    : userRepository.findByUsername(authentication.getName()).map(User::getId).orElse(-1L);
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
