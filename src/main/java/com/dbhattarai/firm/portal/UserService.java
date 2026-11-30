package com.dbhattarai.firm.portal;

import com.dbhattarai.firm.security.AuditService;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service handling admin-only staff user management and authenticated self-service password rotation.
 * Never logs or exposes plaintext passwords, password hashes, or TOTP secrets.
 */
@Service
public class UserService {

    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[A-Za-z0-9._@-]{3,80}$");
    private static final List<String> STAFF_ROLES = List.of("ROLE_ADMIN", "ROLE_EMPLOYEE");

    private final UserRepository userRepository;
    private final TaskRepository taskRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;

    public UserService(
            UserRepository userRepository,
            TaskRepository taskRepository,
            PasswordEncoder passwordEncoder,
            AuditService auditService) {
        this.userRepository = userRepository;
        this.taskRepository = taskRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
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
        User saved = userRepository.save(user);

        auditService.record(
                "USER_CREATED",
                "USER",
                saved.getUsername(),
                "SUCCESS",
                "Provisioned staff account with role " + normalizedRole);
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
        userRepository.save(target);

        auditService.record(
                "USER_PASSWORD_RESET",
                "USER",
                target.getUsername(),
                "SUCCESS",
                "Administrator reset account password");
    }

    @Transactional
    public void changeOwnPassword(ChangeOwnPasswordRequest request, Authentication authentication) {
        if (authentication == null) {
            throw new AccessDeniedException("Authentication required");
        }
        User currentUser = userRepository.findByUsernameIgnoreCase(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("Authenticated user not found"));

        if (!passwordEncoder.matches(request.currentPassword(), currentUser.getPasswordHash())) {
            throw new IllegalArgumentException("Current password is incorrect");
        }
        validatePasswordLength(request.newPassword());
        if (request.currentPassword().equals(request.newPassword())) {
            throw new IllegalArgumentException("New password must differ from the current password");
        }

        currentUser.setPasswordHash(passwordEncoder.encode(request.newPassword()));
        userRepository.save(currentUser);

        auditService.record(
                "OWN_PASSWORD_CHANGED",
                "USER",
                currentUser.getUsername(),
                "SUCCESS",
                "User changed own password");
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
