package com.dbhattarai.firm.config;

import com.dbhattarai.firm.practice.MalwareScanner;
import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Fail-fast production startup validator blocking unsafe configuration in the {@code prod} profile.
 * Never logs secrets or plaintext credentials.
 */
@Component
@Profile("prod")
public class ProductionSafetyValidator {

    private static final Set<String> WEAK_BOOTSTRAP_PASSWORDS = Set.of(
            "password",
            "password123",
            "password1234",
            "password12345",
            "changeme",
            "changeme123",
            "changeme1234",
            "changeme12345",
            "admin",
            "admin123",
            "admin123456",
            "admin1234567",
            "administrator",
            "qwerty123456",
            "123456789012",
            "letmein12345",
            "welcome12345",
            "ca_firm_dev_password",
            "dev-password",
            "defaultpassword",
            "defaultadmin",
            "dbhattarai123",
            "adminpass#2026",
            "e2ebotstrappass#2026",
            "e2ebotstrap"
    );

    private final String corsAllowedOriginsRaw;
    private final boolean sessionCookieSecure;
    private final String vaultStorageDir;
    private final String bootstrapAdminPassword;
    private final MalwareScanner malwareScanner;

    public ProductionSafetyValidator(
            @Value("${app.cors.allowed-origins:}") String corsAllowedOriginsRaw,
            @Value("${server.servlet.session.cookie.secure:false}") boolean sessionCookieSecure,
            @Value("${app.vault.storage-dir:}") String vaultStorageDir,
            @Value("${app.bootstrap.admin.password:}") String bootstrapAdminPassword,
            MalwareScanner malwareScanner) {
        this.corsAllowedOriginsRaw = corsAllowedOriginsRaw;
        this.sessionCookieSecure = sessionCookieSecure;
        this.vaultStorageDir = vaultStorageDir;
        this.bootstrapAdminPassword = bootstrapAdminPassword;
        this.malwareScanner = malwareScanner;
    }

    @PostConstruct
    public void validate() {
        validateCorsOrigins(corsAllowedOriginsRaw);
        validateSessionCookieSecure(sessionCookieSecure);
        validateVaultDirectory(vaultStorageDir, System.getProperty("java.io.tmpdir", "/tmp"));
        validateBootstrapPassword(bootstrapAdminPassword);
        validateClamAv(malwareScanner);
    }

    static void validateCorsOrigins(String rawOrigins) {
        if (rawOrigins == null || rawOrigins.isBlank()) {
            throw new IllegalStateException(
                    "Production startup blocked: CORS_ALLOWED_ORIGINS (app.cors.allowed-origins) must be configured.");
        }
        String[] entries = rawOrigins.split(",");
        int validCount = 0;
        for (String entry : entries) {
            String trimmed = entry.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String lower = trimmed.toLowerCase(Locale.ROOT);
            if ("*".equals(lower) || lower.contains("*")) {
                throw new IllegalStateException(
                        "Production startup blocked: CORS_ALLOWED_ORIGINS must not contain wildcard '*'.");
            }
            if (lower.contains("://localhost")
                    || lower.endsWith("localhost")
                    || lower.contains("localhost:")
                    || lower.contains("127.0.0.1")) {
                throw new IllegalStateException(
                        "Production startup blocked: CORS_ALLOWED_ORIGINS must not contain localhost/loopback origins.");
            }
            validCount++;
        }
        if (validCount == 0) {
            throw new IllegalStateException(
                    "Production startup blocked: CORS_ALLOWED_ORIGINS must contain at least one HTTPS production origin.");
        }
    }

    static void validateSessionCookieSecure(boolean secure) {
        if (!secure) {
            throw new IllegalStateException(
                    "Production startup blocked: server.servlet.session.cookie.secure (SESSION_COOKIE_SECURE) must be true.");
        }
    }

    static void validateVaultDirectory(String storageDirRaw, String javaIoTmpdir) {
        if (storageDirRaw == null || storageDirRaw.isBlank()) {
            throw new IllegalStateException(
                    "Production startup blocked: app.vault.storage-dir (VAULT_STORAGE_DIR) must be configured.");
        }
        Path vaultPath = Path.of(storageDirRaw.trim()).toAbsolutePath().normalize();
        if (javaIoTmpdir != null && !javaIoTmpdir.isBlank()) {
            Path tmpPath = Path.of(javaIoTmpdir.trim()).toAbsolutePath().normalize();
            if (vaultPath.startsWith(tmpPath)) {
                throw new IllegalStateException(
                        "Production startup blocked: VAULT_STORAGE_DIR must not reside under java.io.tmpdir ("
                                + tmpPath + ").");
            }
        }
        try {
            Files.createDirectories(vaultPath);
        } catch (IOException ex) {
            throw new IllegalStateException(
                    "Production startup blocked: cannot initialize VAULT_STORAGE_DIR: " + vaultPath, ex);
        }
        if (!Files.isDirectory(vaultPath) || !Files.isWritable(vaultPath)) {
            throw new IllegalStateException(
                    "Production startup blocked: VAULT_STORAGE_DIR is not a writable directory: " + vaultPath);
        }
        Path probe = null;
        try {
            probe = Files.createTempFile(vaultPath, ".vault-write-probe-", ".tmp");
            Files.writeString(probe, "ok");
        } catch (IOException ex) {
            throw new IllegalStateException(
                    "Production startup blocked: write probe failed in VAULT_STORAGE_DIR: " + vaultPath, ex);
        } finally {
            if (probe != null) {
                try {
                    Files.deleteIfExists(probe);
                } catch (IOException ignored) {
                    // Best-effort probe cleanup
                }
            }
        }
    }

    static void validateBootstrapPassword(String rawPassword) {
        if (rawPassword == null || rawPassword.isEmpty()) {
            return;
        }
        if (rawPassword.length() < 12) {
            throw new IllegalStateException(
                    "Production startup blocked: APP_BOOTSTRAP_ADMIN_PASSWORD must be at least 12 characters.");
        }
        String normalized = rawPassword.trim().toLowerCase(Locale.ROOT);
        if (WEAK_BOOTSTRAP_PASSWORDS.contains(normalized)) {
            throw new IllegalStateException(
                    "Production startup blocked: APP_BOOTSTRAP_ADMIN_PASSWORD uses a prohibited weak or default value.");
        }
        boolean allSameChar = normalized.chars().distinct().count() <= 2;
        if (allSameChar) {
            throw new IllegalStateException(
                    "Production startup blocked: APP_BOOTSTRAP_ADMIN_PASSWORD lacks character diversity.");
        }
    }

    static void validateClamAv(MalwareScanner scanner) {
        if (scanner != null && scanner.isClamavEnabled() && !scanner.ping()) {
            throw new IllegalStateException(
                    "Production startup blocked: ClamAV is enabled but unreachable at "
                            + scanner.getClamavHost() + ":" + scanner.getClamavPort() + ".");
        }
    }
}
