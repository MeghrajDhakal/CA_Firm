package com.dbhattarai.firm.security;

import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import java.security.SecureRandom;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Safely bootstraps the initial firm administrator account when the {@code users} table is empty.
 * Production deployments provide credentials via {@code APP_BOOTSTRAP_ADMIN_USERNAME} and
 * {@code APP_BOOTSTRAP_ADMIN_PASSWORD}; dev mode may optionally generate a one-time startup password.
 */
@Component
@ConditionalOnProperty(name = "app.bootstrap.enabled", havingValue = "true", matchIfMissing = true)
@Order(10)
public class AdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapRunner.class);
    private static final int MIN_PASSWORD_LENGTH = 12;

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final String adminUsername;
    private final String adminPassword;
    private final String adminFullName;
    private final boolean allowGeneratedDevPassword;
    private final boolean forcePasswordChange;

    public AdminBootstrapRunner(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            AuditService auditService,
            String adminUsername,
            String adminPassword,
            String adminFullName,
            boolean allowGeneratedDevPassword) {
        this(
                userRepository,
                passwordEncoder,
                auditService,
                adminUsername,
                adminPassword,
                adminFullName,
                allowGeneratedDevPassword,
                true);
    }

    @Autowired
    public AdminBootstrapRunner(
            UserRepository userRepository,
            PasswordEncoder passwordEncoder,
            AuditService auditService,
            @Value("${app.bootstrap.admin.username:}") String adminUsername,
            @Value("${app.bootstrap.admin.password:}") String adminPassword,
            @Value("${app.bootstrap.admin.full-name:CA Deepak Bhattarai}") String adminFullName,
            @Value("${app.bootstrap.allow-generated-dev-password:false}") boolean allowGeneratedDevPassword,
            @Value("${app.bootstrap.force-password-change:true}") boolean forcePasswordChange) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
        this.adminUsername = adminUsername != null ? adminUsername.trim() : "";
        this.adminPassword = adminPassword != null ? adminPassword : "";
        this.adminFullName = adminFullName != null && !adminFullName.isBlank()
                ? adminFullName.trim()
                : "CA Deepak Bhattarai";
        this.allowGeneratedDevPassword = allowGeneratedDevPassword;
        this.forcePasswordChange = forcePasswordChange;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (userRepository.count() > 0) {
            return;
        }

        if (!adminUsername.isEmpty() && !adminPassword.isEmpty()) {
            if (adminPassword.length() < MIN_PASSWORD_LENGTH) {
                throw new IllegalStateException(
                        "APP_BOOTSTRAP_ADMIN_PASSWORD must be at least " + MIN_PASSWORD_LENGTH + " characters.");
            }
            createAdmin(adminUsername, adminPassword);
            log.info("Bootstrapped initial ROLE_ADMIN portal user '{}'.", adminUsername);
            return;
        }

        if (allowGeneratedDevPassword) {
            String devUsername = adminUsername.isEmpty() ? "partner.admin" : adminUsername;
            byte[] rand = new byte[15];
            new SecureRandom().nextBytes(rand);
            String generatedPassword = Base64.getUrlEncoder().withoutPadding().encodeToString(rand);
            createAdmin(devUsername, generatedPassword);
            log.warn("DEV MODE ONLY: Bootstrapped initial ROLE_ADMIN '{}' with one-time password: {}",
                    devUsername, generatedPassword);
            return;
        }

        log.warn("Portal users table is empty and APP_BOOTSTRAP_ADMIN_USERNAME/APP_BOOTSTRAP_ADMIN_PASSWORD "
                + "are not set. No default admin account was created.");
    }

    private void createAdmin(String username, String rawPassword) {
        User admin = new User(
                username,
                passwordEncoder.encode(rawPassword),
                adminFullName,
                "ROLE_ADMIN",
                true);
        admin.setMustChangePassword(forcePasswordChange);
        userRepository.save(admin);
        auditService.recordAs(
                "system-bootstrap",
                "SYSTEM",
                "ADMIN_BOOTSTRAP",
                "USER",
                username,
                "SUCCESS",
                "Initial ROLE_ADMIN user provisioned");
    }
}
