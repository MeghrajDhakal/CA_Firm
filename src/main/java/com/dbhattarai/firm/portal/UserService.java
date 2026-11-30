package com.dbhattarai.firm.portal;

import com.dbhattarai.firm.security.AuditService;
import com.dbhattarai.firm.security.MfaAuthenticationSuccessHandler;
import com.dbhattarai.firm.security.MfaRecoveryCodeService;
import com.dbhattarai.firm.security.TotpMfaService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service handling admin-only staff user management, temporary password lifecycle,
 * session version invalidation, MFA resets, and authenticated password rotation.
 * Never logs or exposes plaintext passwords, password hashes, TOTP secrets, or recovery codes.
 */
@Service
public class UserService {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9._@-]{3,80}$");
    private static final List<String> STAFF_ROLES = List.of("ROLE_ADMIN", "ROLE_EMPLOYEE");

    private final UserRepository userRepository;
    private final TaskRepository taskRepository;
    private final PasswordEncoder passwordEncoder;
    private final TotpMfaService totpMfaService;
    private final MfaRecoveryCodeService recoveryCodeService;
    private final AuditService auditService;
    private final long tempPasswordTtlHours;

    public UserService(
            UserRepository userRepository,
            TaskRepository taskRepository,
            PasswordEncoder passwordEncoder,
            TotpMfaService totpMfaService,
            MfaRecoveryCodeService recoveryCodeService,
            AuditService auditService,
            @Value("${app.security.temp-password-ttl-hours:24}") long tempPasswordTtlHours) {
        this.userRepository = userRepository;
        this.taskRepository = taskRepository;
        this.passwordEncoder = passwordEncoder;
        this.totpMfaService = totpMfaService;
        this.recoveryCodeService = recoveryCodeService;
        this.auditService = auditService;
        this.tempPasswordTtlHours = Math.max(1L, tempPasswordTtlHours);
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public List<StaffUserDto> listStaffUsers() {
        Map<Long, Long> openTaskCounts = loadOpenTaskCountsByUser();
        return userRepository.findByRoleInOrderByIdAsc(STAFF_ROLES).stream()
                .map(user -> StaffUserDto.from(user, openTaskCounts.getOrDefault(user.getId(), 0L)))
                .toList();
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public StaffUserDto createStaffUser(CreateUserRequest request) {
        String cleanUsername = request.username() != null ? request.username().trim() : "";
        if (!USERNAME_PATTERN.matcher(cleanUsername).matches()) {
            throw new IllegalArgumentException(
                    "Username must be 3-80 characters using letters, digits, or . _ @ -");
        }
        if (userRepository.existsByUsernameIgnoreCase(cleanUsername)) {
            throw new ConflictException("Username already exists: " + cleanUsername);
        }

        String normalizedRole = normalizeStaffRole(request.role());
        String cleanFullName = sanitizeName(request.fullName());
        validatePasswordLength(request.password());

        User user = new User(
                cleanUsername,
                passwordEncoder.encode(request.password()),
                cleanFullName,
                normalizedRole,
                true);
        Instant deadline = Instant.now().plus(Duration.ofHours(tempPasswordTtlHours));
        user.setMustChangePassword(true);
        user.setTempPasswordExpiresAt(deadline);
        user.setMfaEnrollmentExpiresAt(deadline);
        User saved = userRepository.save(user);

        auditService.record(
                "USER_CREATED",
                "USER",
                saved.getUsername(),
                "SUCCESS",
                "Provisioned staff account with role " + normalizedRole + " (temp password expires in "
                        + tempPasswordTtlHours + "h)");
        return StaffUserDto.from(saved, 0L);
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public StaffUserDto setUserEnabled(Long userId, boolean enabled, Authentication authentication) {
        User target = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + userId));

        if (!enabled && authentication != null && target.getUsername().equalsIgnoreCase(authentication.getName())) {
            throw new IllegalArgumentException("Administrators cannot disable their own account");
        }

        target.setEnabled(enabled);
        if (!enabled) {
            target.incrementSessionVersion();
        }
        User saved = userRepository.save(target);
        long openTasks = taskRepository.countByAssignedToIdAndStatusNot(saved.getId(), TaskStatus.COMPLETED);

        auditService.record(
                enabled ? "USER_ENABLED" : "USER_DISABLED",
                "USER",
                saved.getUsername(),
                "SUCCESS",
                "Account enabled=" + enabled + ", openTaskCount=" + openTasks);
        return StaffUserDto.from(saved, openTasks);
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public void adminResetPassword(Long userId, String newPassword) {
        validatePasswordLength(newPassword);
        User target = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + userId));
        target.setPasswordHash(passwordEncoder.encode(newPassword));
        Instant deadline = Instant.now().plus(Duration.ofHours(tempPasswordTtlHours));
        target.setMustChangePassword(true);
        target.setTempPasswordExpiresAt(deadline);
        if (!target.isMfaEnabled()) {
            target.setMfaEnrollmentExpiresAt(deadline);
        }
        target.incrementSessionVersion();
        userRepository.save(target);

        auditService.record(
                "USER_PASSWORD_RESET",
                "USER",
                target.getUsername(),
                "SUCCESS",
                "Administrator set temporary password (all sessions invalidated)");
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public StaffUserDto resetUserMfa(
            Long userId,
            String verificationCode,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        User target = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + userId));

        boolean selfReset = authentication != null && target.getUsername().equalsIgnoreCase(authentication.getName());
        if (selfReset && target.isMfaEnabled()) {
            boolean validTotp = totpMfaService.verifyCode(target.getTotpSecret(), verificationCode);
            boolean validRecovery = !validTotp && recoveryCodeService.consumeRecoveryCode(target, verificationCode);
            if (!validTotp && !validRecovery) {
                auditService.record(
                        "MFA_RESET_REJECTED",
                        "USER",
                        target.getUsername(),
                        "FAILURE",
                        "Self MFA reset rejected without valid TOTP or recovery code");
                throw new AccessDeniedException(
                        "Current 6-digit TOTP code or recovery code is required to reset your own MFA");
            }
            if (validRecovery) {
                auditService.record(
                        "MFA_RECOVERY_CODE_USED",
                        "USER",
                        target.getUsername(),
                        "SUCCESS",
                        "Recovery code used for self MFA reset");
            }
        }

        target.setTotpSecret(null);
        target.setMfaEnabled(false);
        target.incrementSessionVersion();
        User saved = userRepository.save(target);
        recoveryCodeService.revokeAllCodes(saved.getId());

        if (selfReset && httpRequest != null) {
            HttpSession session = httpRequest.getSession(false);
            if (session != null) {
                session.setAttribute(
                        MfaAuthenticationSuccessHandler.SESSION_USER_VERSION_ATTR,
                        saved.getSessionVersion());
                session.removeAttribute(MfaAuthenticationSuccessHandler.MFA_VERIFIED_ATTR);
                session.setAttribute(MfaAuthenticationSuccessHandler.MFA_PENDING_ATTR, saved.getId());
            }
        }

        long openTasks = taskRepository.countByAssignedToIdAndStatusNot(saved.getId(), TaskStatus.COMPLETED);
        auditService.record(
                "MFA_RESET_BY_ADMIN",
                "USER",
                saved.getUsername(),
                "SUCCESS",
                "Administrator reset TOTP MFA and invalidated active sessions");
        return StaffUserDto.from(saved, openTasks);
    }

    /**
     * Rotates the authenticated user's own password, clears temporary-password flags,
     * and invalidates all OTHER active sessions while keeping the initiating session alive.
     *
     * @return next redirect path for interactive callers ({@code /portal/mfa} or {@code /portal})
     */
    @Transactional
    public String changeOwnPassword(
            ChangeOwnPasswordRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        if (authentication == null) {
            throw new AccessDeniedException("Authentication required");
        }
        User currentUser = userRepository.findByUsernameIgnoreCase(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("Authenticated user not found"));

        if (currentUser.isTempPasswordExpired(Instant.now())) {
            throw new IllegalArgumentException(
                    "Your temporary password has expired. Ask an administrator to reset it.");
        }
        if (!passwordEncoder.matches(request.currentPassword(), currentUser.getPasswordHash())) {
            throw new IllegalArgumentException("Current password is incorrect");
        }
        validatePasswordLength(request.newPassword());
        if (request.currentPassword().equals(request.newPassword())) {
            throw new IllegalArgumentException("New password must differ from the current password");
        }

        currentUser.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        currentUser.setMustChangePassword(false);
        currentUser.setTempPasswordExpiresAt(null);
        currentUser.incrementSessionVersion();
        User saved = userRepository.save(currentUser);

        boolean mfaVerifiedInSession = false;
        if (httpRequest != null) {
            HttpSession session = httpRequest.getSession(false);
            if (session != null) {
                session.setAttribute(
                        MfaAuthenticationSuccessHandler.SESSION_USER_VERSION_ATTR,
                        saved.getSessionVersion());
                mfaVerifiedInSession = Boolean.TRUE.equals(
                        session.getAttribute(MfaAuthenticationSuccessHandler.MFA_VERIFIED_ATTR));
            }
        }

        auditService.record(
                "OWN_PASSWORD_CHANGED",
                "USER",
                saved.getUsername(),
                "SUCCESS",
                "User changed own password (other sessions invalidated)");

        boolean isStaff = "ROLE_ADMIN".equals(saved.getRole()) || "ROLE_EMPLOYEE".equals(saved.getRole());
        if ((isStaff || saved.isMfaEnabled()) && !mfaVerifiedInSession) {
            return "/portal/mfa";
        }
        return "/portal";
    }

    private Map<Long, Long> loadOpenTaskCountsByUser() {
        Map<Long, Long> map = new HashMap<>();
        for (Object[] row : taskRepository.countOpenTasksGrouped(TaskStatus.COMPLETED)) {
            if (row[0] instanceof Long userId && row[1] instanceof Number count) {
                map.put(userId, count.longValue());
            }
        }
        return map;
    }

    private static String normalizeStaffRole(String rawRole) {
        if (rawRole == null || rawRole.isBlank()) {
            throw new IllegalArgumentException("Role must be EMPLOYEE or ADMIN");
        }
        String upper = rawRole.trim().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "EMPLOYEE", "ROLE_EMPLOYEE" -> "ROLE_EMPLOYEE";
            case "ADMIN", "ROLE_ADMIN" -> "ROLE_ADMIN";
            default -> throw new IllegalArgumentException("Staff role must be EMPLOYEE or ADMIN");
        };
    }

    private static void validatePasswordLength(String password) {
        if (password == null || password.length() < 12 || password.length() > 128) {
            throw new IllegalArgumentException("Password must be between 12 and 128 characters");
        }
    }

    private static String sanitizeName(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("Full name is required");
        }
        String cleaned = raw.replaceAll("[\\u0000-\\u001F\\u007F<>]", "").trim();
        if (cleaned.isEmpty() || cleaned.length() > 120) {
            throw new IllegalArgumentException("Full name must be 1-120 valid characters");
        }
        return cleaned;
    }
}
