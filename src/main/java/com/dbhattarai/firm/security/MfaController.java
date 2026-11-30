package com.dbhattarai.firm.security;

import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.Map;
import org.springframework.http.HttpStatus;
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
 * Handles mandatory TOTP MFA enrollment and challenge verification for portal staff and users.
 */
@Controller
public class MfaController {

    private static final String PENDING_TOTP_SECRET_ATTR = "MFA_PENDING_NEW_SECRET";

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
    @Transactional
    public String mfaPage(Authentication authentication, Model model) {
        if (authentication == null) {
            return "redirect:/portal/login";
        }
        User user = userRepository.findByUsernameIgnoreCase(authentication.getName()).orElse(null);
        if (user == null) {
            return "redirect:/portal/login";
        }
        model.addAttribute("username", user.getUsername());
        boolean enrollmentMode = !user.isMfaEnabled();
        model.addAttribute("enrollmentMode", enrollmentMode);
        if (enrollmentMode) {
            String secret = user.getTotpSecret();
            if (secret == null || secret.isBlank()) {
                secret = totpMfaService.generateSecret();
                user.setTotpSecret(secret);
                userRepository.save(user);
            }
            model.addAttribute("enrollmentSecret", secret);
            model.addAttribute("otpauthUri", totpMfaService.buildOtpAuthUri(user.getUsername(), secret));
        }
        return "portal/mfa";
    }

    @PostMapping("/portal/mfa")
    @Transactional
    public String verifyMfa(
            @RequestParam("code") String code,
            Authentication authentication,
            HttpServletRequest request) {
        if (authentication == null) {
            return "redirect:/portal/login";
        }
        User user = userRepository.findByUsernameIgnoreCase(authentication.getName()).orElse(null);
        if (user == null || user.getTotpSecret() == null) {
            return "redirect:/portal/mfa?error";
        }

        if (totpMfaService.verifyCode(user.getTotpSecret(), code)) {
            if (!user.isMfaEnabled()) {
                user.setMfaEnabled(true);
                userRepository.save(user);
                auditService.record("MFA_ENABLED", "USER", user.getUsername(), "SUCCESS", "TOTP MFA enrolled via portal");
            }
            HttpSession session = request.getSession(true);
            session.removeAttribute(MfaAuthenticationSuccessHandler.MFA_PENDING_ATTR);
            session.setAttribute(MfaAuthenticationSuccessHandler.MFA_VERIFIED_ATTR, Boolean.TRUE);
            auditService.record("MFA_VERIFIED", "SESSION", user.getUsername(), "SUCCESS", "TOTP challenge verified");
            return "redirect:/portal";
        }

        auditService.record("MFA_FAILED", "SESSION", user.getUsername(), "FAILURE", "Invalid TOTP code supplied");
        return "redirect:/portal/mfa?error";
    }

    @PostMapping("/api/portal/mfa/enroll")
    @ResponseBody
    @Transactional
    public ResponseEntity<Map<String, Object>> enrollMfa(
            @RequestBody(required = false) Map<String, String> body,
            Authentication authentication,
            HttpServletRequest request) {
        User user = userRepository.findByUsernameIgnoreCase(authentication.getName())
                .orElseThrow(() -> new IllegalStateException("Authenticated user not found"));

        if (user.isMfaEnabled()) {
            String currentCode = body != null
                    ? (body.get("currentCode") != null ? body.get("currentCode") : body.get("code"))
                    : null;
            if (!totpMfaService.verifyCode(user.getTotpSecret(), currentCode)) {
                auditService.record(
                        "MFA_REENROLL_REJECTED",
                        "USER",
                        user.getUsername(),
                        "FAILURE",
                        "Rejected MFA secret overwrite without valid current TOTP code");
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                        "success", false,
                        "error", "Valid current TOTP code is required to reconfigure MFA."
                ));
            }
            String pendingSecret = totpMfaService.generateSecret();
            request.getSession(true).setAttribute(PENDING_TOTP_SECRET_ATTR, pendingSecret);
            auditService.record("MFA_REENROLL_INITIATED", "USER", user.getUsername(), "SUCCESS", "Pending TOTP rotation prepared");
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "secret", pendingSecret,
                    "otpauthUri", totpMfaService.buildOtpAuthUri(user.getUsername(), pendingSecret)
            ));
        }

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
            @RequestBody(required = false) Map<String, String> body,
            Authentication authentication,
            HttpServletRequest request) {
        String code = body != null ? body.get("code") : null;
        User user = userRepository.findByUsernameIgnoreCase(authentication.getName())
                .orElseThrow(() -> new IllegalStateException("Authenticated user not found"));

        HttpSession session = request.getSession(false);
        String pendingSecret = session != null
                ? (String) session.getAttribute(PENDING_TOTP_SECRET_ATTR)
                : null;
        String targetSecret = (pendingSecret != null && !pendingSecret.isBlank())
                ? pendingSecret
                : user.getTotpSecret();

        if (targetSecret == null || !totpMfaService.verifyCode(targetSecret, code)) {
            auditService.record("MFA_ENROLL_FAILED", "USER", user.getUsername(), "FAILURE", "Invalid confirmation code");
            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "error", "Invalid 6-digit TOTP verification code."
            ));
        }

        user.setTotpSecret(targetSecret);
        user.setMfaEnabled(true);
        userRepository.save(user);

        HttpSession activeSession = request.getSession(true);
        activeSession.removeAttribute(PENDING_TOTP_SECRET_ATTR);
        activeSession.removeAttribute(MfaAuthenticationSuccessHandler.MFA_PENDING_ATTR);
        activeSession.setAttribute(MfaAuthenticationSuccessHandler.MFA_VERIFIED_ATTR, Boolean.TRUE);

        auditService.record("MFA_ENABLED", "USER", user.getUsername(), "SUCCESS", "TOTP MFA activated");
        return ResponseEntity.ok(Map.of(
                "success", true,
                "mfaEnabled", true
        ));
    }
}
