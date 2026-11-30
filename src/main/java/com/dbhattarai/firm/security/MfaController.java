package com.dbhattarai.firm.security;

import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * Handles TOTP MFA challenge verification and self-service MFA enrollment for portal users.
 */
@Controller
public class MfaController {

    private final UserRepository userRepository;
    private final TotpMfaService totpMfaService;
    private final AuditService auditService;

    public MfaController(
            UserRepository userRepository,
            TotpMfaService totpMfaService,
            AuditService auditService) {
        this.userRepository = userRepository;
        this.totpMfaService = totpMfaService;
        this.auditService = auditService;
    }

    @GetMapping("/portal/mfa")
    public String mfaPage(Authentication authentication, Model model) {
        if (authentication == null) {
            return "redirect:/portal/login";
        }
        model.addAttribute("username", authentication.getName());
        return "portal/mfa";
    }

    @PostMapping("/portal/mfa")
    @Transactional(readOnly = true)
    public String verifyMfa(
            @RequestParam("code") String code,
            Authentication authentication,
            HttpServletRequest request) {
        if (authentication == null) {
            return "redirect:/portal/login";
        }
        User user = userRepository.findByUsername(authentication.getName()).orElse(null);
        if (user == null || user.getTotpSecret() == null) {
            return "redirect:/portal/mfa?error";
        }

        if (totpMfaService.verifyCode(user.getTotpSecret(), code)) {
            HttpSession session = request.getSession(false);
            if (session != null) {
                session.removeAttribute(MfaAuthenticationSuccessHandler.MFA_PENDING_ATTR);
                session.setAttribute(MfaAuthenticationSuccessHandler.MFA_VERIFIED_ATTR, Boolean.TRUE);
            }
            auditService.record("MFA_VERIFIED", "SESSION", user.getUsername(), "SUCCESS", "TOTP challenge verified");
            return "redirect:/portal";
        }

        auditService.record("MFA_FAILED", "SESSION", user.getUsername(), "FAILURE", "Invalid TOTP code supplied");
        return "redirect:/portal/mfa?error";
    }

    @PostMapping("/api/portal/mfa/enroll")
    @ResponseBody
    @Transactional
    public ResponseEntity<Map<String, Object>> enrollMfa(Authentication authentication) {
        User user = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new IllegalStateException("Authenticated user not found"));
        String secret = totpMfaService.generateSecret();
        user.setTotpSecret(secret);
        user.setMfaEnabled(false);
        userRepository.save(user);

        auditService.record("MFA_ENROLL_INITIATED", "USER", user.getUsername(), "SUCCESS", "TOTP secret generated");
        return ResponseEntity.ok(Map.of(
                "success", true,
                "secret", secret,
                "otpauthUri", totpMfaService.buildOtpAuthUri(user.getUsername(), secret)
        ));
    }

    @PostMapping("/api/portal/mfa/confirm")
    @ResponseBody
    @Transactional
    public ResponseEntity<Map<String, Object>> confirmMfa(
            @RequestBody Map<String, String> body,
            Authentication authentication) {
        String code = body != null ? body.get("code") : null;
        User user = userRepository.findByUsername(authentication.getName())
                .orElseThrow(() -> new IllegalStateException("Authenticated user not found"));
        if (user.getTotpSecret() == null || !totpMfaService.verifyCode(user.getTotpSecret(), code)) {
            auditService.record("MFA_ENROLL_FAILED", "USER", user.getUsername(), "FAILURE", "Invalid confirmation code");
            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "error", "Invalid 6-digit TOTP verification code."
            ));
        }

        user.setMfaEnabled(true);
        userRepository.save(user);
        auditService.record("MFA_ENABLED", "USER", user.getUsername(), "SUCCESS", "TOTP MFA activated");
        return ResponseEntity.ok(Map.of(
                "success", true,
                "mfaEnabled", true
        ));
    }
}
