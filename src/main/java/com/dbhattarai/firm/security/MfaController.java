package com.dbhattarai.firm.security;

import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

/**
 * Handles mandatory TOTP MFA enrollment, TOTP/recovery challenge verification,
 * one-time recovery code display, and recovery code regeneration.
 */
@Controller
public class MfaController {

    private static final String PENDING_TOTP_SECRET_ATTR = "MFA_PENDING_NEW_SECRET";
    static final String ONETIME_RECOVERY_CODES_ATTR = "MFA_ONETIME_RECOVERY_CODES";

    private final UserRepository userRepository;
    private final TotpMfaService totpMfaService;
    private final MfaRecoveryCodeService recoveryCodeService;
    private final RateLimitService rateLimitService;
    private final AuditService auditService;

    public MfaController(
            UserRepository userRepository,
            TotpMfaService totpMfaService,
            MfaRecoveryCodeService recoveryCodeService,
            RateLimitService rateLimitService,
            AuditService auditService) {
        this.userRepository = userRepository;
        this.totpMfaService = totpMfaService;
        this.recoveryCodeService = recoveryCodeService;
        this.rateLimitService = rateLimitService;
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
            String otpauthUri = totpMfaService.buildOtpAuthUri(user.getUsername(), secret);
            model.addAttribute("otpauthUri", otpauthUri);
            model.addAttribute("qrCodeDataUri", totpMfaService.buildQrCodeDataUri(otpauthUri));
        }
        return "portal/mfa";
    }

    @GetMapping("/portal/mfa/recovery")
    public String recoveryCodesOncePage(HttpServletRequest request, Model model) {
        HttpSession session = request.getSession(false);
        List<String> codes = null;
        if (session != null) {
            Object raw = session.getAttribute(ONETIME_RECOVERY_CODES_ATTR);
            session.removeAttribute(ONETIME_RECOVERY_CODES_ATTR);
            if (raw instanceof List<?> list) {
                codes = list.stream().map(String::valueOf).toList();
            }
        }
        model.addAttribute("recoveryCodes", codes);
        return "portal/mfa-recovery";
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
            markMfaFailure(authentication.getName(), request, "Missing TOTP secret");
            return "redirect:/portal/mfa?error";
        }

        String clientIp = ClientIpResolver.resolveClientIp(request);

        if (!user.isMfaEnabled()) {
            if (user.isMfaEnrollmentExpired(Instant.now())) {
                HttpSession existing = request.getSession(false);
                if (existing != null) {
                    existing.invalidate();
                }
                SecurityContextHolder.clearContext();
                auditService.record("MFA_ENROLL_EXPIRED", "USER", user.getUsername(), "FAILURE",
                        "First-time MFA enrollment deadline expired");
                return "redirect:/portal/login?mfaExpired";
            }
            if (totpMfaService.verifyCode(user.getTotpSecret(), code)) {
                user.setMfaEnabled(true);
                user.setMfaEnrollmentExpiresAt(null);
                userRepository.save(user);
                List<String> recoveryCodes = recoveryCodeService.generateAndReplaceCodes(user);
                auditService.record(
                        "MFA_ENABLED",
                        "USER",
                        user.getUsername(),
                        "SUCCESS",
                        "TOTP MFA enrolled via portal");

                HttpSession session = markSessionMfaVerified(request, user, clientIp);
                session.setAttribute(ONETIME_RECOVERY_CODES_ATTR, recoveryCodes);
                return "redirect:/portal/mfa/recovery";
            }
            markMfaFailure(user.getUsername(), request, "Invalid enrollment TOTP code");
            return "redirect:/portal/mfa?error";
        }

        if (totpMfaService.verifyCode(user.getTotpSecret(), code)) {
            markSessionMfaVerified(request, user, clientIp);
            auditService.record(
                    "MFA_VERIFIED",
                    "SESSION",
                    user.getUsername(),
                    "SUCCESS",
                    "TOTP challenge verified");
            return user.isMustChangePassword() ? "redirect:/portal/change-password" : "redirect:/portal";
        }

        if (recoveryCodeService.consumeRecoveryCode(user, code)) {
            markSessionMfaVerified(request, user, clientIp);
            auditService.record(
                    "MFA_RECOVERY_CODE_USED",
                    "SESSION",
                    user.getUsername(),
                    "SUCCESS",
                    "Single-use recovery code consumed at MFA challenge");
            return user.isMustChangePassword() ? "redirect:/portal/change-password" : "redirect:/portal";
        }

        markMfaFailure(user.getUsername(), request, "Invalid TOTP or recovery code supplied");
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
            auditService.record(
                    "MFA_REENROLL_INITIATED",
                    "USER",
                    user.getUsername(),
                    "SUCCESS",
                    "Pending TOTP rotation prepared");
            String pendingOtpauthUri = totpMfaService.buildOtpAuthUri(user.getUsername(), pendingSecret);
            return ResponseEntity.ok(Map.of(
                    "success", true,
                    "secret", pendingSecret,
                    "otpauthUri", pendingOtpauthUri,
                    "qrCodeDataUri", totpMfaService.buildQrCodeDataUri(pendingOtpauthUri)
            ));
        }

        if (user.isMfaEnrollmentExpired(Instant.now())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "success", false,
                    "error", "First-time MFA enrollment window has expired. Ask an administrator to reset your account."
            ));
        }

        String secret = totpMfaService.generateSecret();
        user.setTotpSecret(secret);
        user.setMfaEnabled(false);
        userRepository.save(user);

        auditService.record("MFA_ENROLL_INITIATED", "USER", user.getUsername(), "SUCCESS", "TOTP secret generated");
        String otpauthUri = totpMfaService.buildOtpAuthUri(user.getUsername(), secret);
        return ResponseEntity.ok(Map.of(
                "success", true,
                "secret", secret,
                "otpauthUri", otpauthUri,
                "qrCodeDataUri", totpMfaService.buildQrCodeDataUri(otpauthUri)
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

        if (!user.isMfaEnabled() && user.isMfaEnrollmentExpired(Instant.now())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "success", false,
                    "error", "First-time MFA enrollment window has expired. Ask an administrator to reset your account."
            ));
        }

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
        user.setMfaEnrollmentExpiresAt(null);
        userRepository.save(user);

        List<String> recoveryCodes = recoveryCodeService.generateAndReplaceCodes(user);

        HttpSession activeSession = request.getSession(true);
        activeSession.removeAttribute(PENDING_TOTP_SECRET_ATTR);
        activeSession.removeAttribute(MfaAuthenticationSuccessHandler.MFA_PENDING_ATTR);
        activeSession.setAttribute(MfaAuthenticationSuccessHandler.MFA_VERIFIED_ATTR, Boolean.TRUE);
        activeSession.setAttribute(MfaAuthenticationSuccessHandler.SESSION_USER_VERSION_ATTR, user.getSessionVersion());

        auditService.record("MFA_ENABLED", "USER", user.getUsername(), "SUCCESS", "TOTP MFA activated");
        return ResponseEntity.ok(Map.of(
                "success", true,
                "mfaEnabled", true,
                "recoveryCodes", recoveryCodes
        ));
    }

    @PostMapping("/api/portal/mfa/recovery-codes/regenerate")
    @ResponseBody
    @Transactional
    public ResponseEntity<Map<String, Object>> regenerateRecoveryCodes(
            @RequestBody(required = false) Map<String, String> body,
            Authentication authentication) {
        User user = userRepository.findByUsernameIgnoreCase(authentication.getName())
                .orElseThrow(() -> new IllegalStateException("Authenticated user not found"));
        String code = body != null
                ? (body.get("code") != null ? body.get("code") : body.get("currentCode"))
                : null;

        if (!user.isMfaEnabled() || !totpMfaService.verifyCode(user.getTotpSecret(), code)) {
            auditService.record(
                    "MFA_RECOVERY_REGEN_REJECTED",
                    "USER",
                    user.getUsername(),
                    "FAILURE",
                    "Rejected recovery code regeneration without valid TOTP code");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of(
                    "success", false,
                    "error", "Valid 6-digit TOTP verification code is required to regenerate recovery codes."
            ));
        }

        List<String> codes = recoveryCodeService.generateAndReplaceCodes(user);
        auditService.record(
                "MFA_RECOVERY_CODES_REGENERATED",
                "USER",
                user.getUsername(),
                "SUCCESS",
                "Regenerated 10 single-use recovery codes");
        return ResponseEntity.ok(Map.of(
                "success", true,
                "recoveryCodes", codes
        ));
    }

    private HttpSession markSessionMfaVerified(HttpServletRequest request, User user, String clientIp) {
        request.setAttribute(AuthRateLimitFilter.AUTH_OUTCOME_ATTR, AuthRateLimitFilter.AUTH_OUTCOME_SUCCESS);
        rateLimitService.reset(
                RateLimitService.userIpKey(user.getUsername(), clientIp),
                AuthRateLimitFilter.MFA_USER_IP_BUCKET);
        HttpSession session = request.getSession(true);
        session.removeAttribute(MfaAuthenticationSuccessHandler.MFA_PENDING_ATTR);
        session.setAttribute(MfaAuthenticationSuccessHandler.MFA_VERIFIED_ATTR, Boolean.TRUE);
        session.setAttribute(MfaAuthenticationSuccessHandler.SESSION_USER_VERSION_ATTR, user.getSessionVersion());
        return session;
    }

    private void markMfaFailure(String username, HttpServletRequest request, String detail) {
        request.setAttribute(AuthRateLimitFilter.AUTH_OUTCOME_ATTR, AuthRateLimitFilter.AUTH_OUTCOME_FAILURE);
        auditService.record("MFA_FAILED", "SESSION", username, "FAILURE", detail);
    }
}
