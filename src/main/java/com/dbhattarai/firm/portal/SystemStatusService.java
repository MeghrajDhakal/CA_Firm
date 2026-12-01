package com.dbhattarai.firm.portal;

import com.dbhattarai.firm.practice.MalwareScanner;
import com.dbhattarai.firm.practice.NotificationOutboxRepository;
import com.dbhattarai.firm.security.PiiCryptoService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

/**
 * Admin-only operational diagnostics reporting database reachability, encryption key ring versions
 * (never key material), vault writability, ClamAV reachability, Flyway migration state, notification
 * outbox backlog, and the last backup marker timestamp.
 */
@Service
public class SystemStatusService {

    private static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");

    private final JdbcTemplate jdbcTemplate;
    private final PiiCryptoService piiCryptoService;
    private final MalwareScanner malwareScanner;
    private final ObjectProvider<Flyway> flywayProvider;
    private final NotificationOutboxRepository outboxRepository;
    private final Path vaultStorageDir;
    private final Path backupStatusFile;

    public SystemStatusService(
            JdbcTemplate jdbcTemplate,
            PiiCryptoService piiCryptoService,
            MalwareScanner malwareScanner,
            ObjectProvider<Flyway> flywayProvider,
            NotificationOutboxRepository outboxRepository,
            @Value("${app.vault.storage-dir}") String vaultStorageDirPath,
            @Value("${app.backup.status-file:}") String backupStatusFilePath) {
        this.jdbcTemplate = jdbcTemplate;
        this.piiCryptoService = piiCryptoService;
        this.malwareScanner = malwareScanner;
        this.flywayProvider = flywayProvider;
        this.outboxRepository = outboxRepository;
        this.vaultStorageDir = Path.of(vaultStorageDirPath).toAbsolutePath().normalize();
        this.backupStatusFile = (backupStatusFilePath != null && !backupStatusFilePath.isBlank())
                ? Path.of(backupStatusFilePath.trim()).toAbsolutePath().normalize()
                : this.vaultStorageDir.resolve(".last-backup-timestamp");
    }

    @PreAuthorize("hasRole('ADMIN')")
    public SystemStatusDto getSystemStatus() {
        boolean dbReachable = checkDatabase();

        List<String> versions = piiCryptoService.getKeyRingVersions();
        KeyRingStatusDto keyRingStatus = new KeyRingStatusDto(
                !versions.isEmpty(),
                piiCryptoService.getActiveKeyVersion(),
                versions);

        boolean vaultWritable = checkVaultWritable();

        boolean clamavEnabled = malwareScanner.isClamavEnabled();
        boolean clamavReachable = clamavEnabled && malwareScanner.ping();
        String clamavStatus = !clamavEnabled ? "DISABLED" : (clamavReachable ? "REACHABLE" : "UNREACHABLE");
        ClamAvStatusDto clamAvDto = new ClamAvStatusDto(clamavEnabled, clamavReachable, clamavStatus);

        int pendingMigrations = countPendingMigrations();
        long outboxBacklogCount = dbReachable ? outboxRepository.countByStatus("PENDING") : -1L;
        String lastBackupTimestamp = readLastBackupTimestamp();

        return new SystemStatusDto(
                dbReachable,
                keyRingStatus,
                vaultWritable,
                clamAvDto,
                pendingMigrations,
                outboxBacklogCount,
                lastBackupTimestamp,
                Instant.now().atZone(IST_ZONE).toOffsetDateTime().toString());
    }

    private boolean checkDatabase() {
        try {
            Integer res = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            return res != null && res == 1;
        } catch (Exception ex) {
            return false;
        }
    }

    private boolean checkVaultWritable() {
        try {
            Files.createDirectories(vaultStorageDir);
            if (!Files.isDirectory(vaultStorageDir) || !Files.isWritable(vaultStorageDir)) {
                return false;
            }
            Path probe = Files.createTempFile(vaultStorageDir, ".status-probe-", ".tmp");
            Files.deleteIfExists(probe);
            return true;
        } catch (IOException ex) {
            return false;
        }
    }

    private int countPendingMigrations() {
        Flyway flyway = flywayProvider.getIfAvailable();
        if (flyway != null) {
            return flyway.info().pending().length;
        }
        try {
            Integer failed = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM flyway_schema_history WHERE success = FALSE",
                    Integer.class);
            return failed != null ? failed : 0;
        } catch (Exception ex) {
            return -1;
        }
    }

    private String readLastBackupTimestamp() {
        try {
            if (!Files.isRegularFile(backupStatusFile)) {
                return null;
            }
            String content = Files.readString(backupStatusFile).trim();
            return content.isEmpty() ? null : content;
        } catch (IOException ex) {
            return null;
        }
    }

    public record KeyRingStatusDto(boolean loaded, String activeVersion, List<String> versions) {}

    public record ClamAvStatusDto(boolean enabled, boolean reachable, String status) {}

    public record SystemStatusDto(
            boolean dbReachable,
            KeyRingStatusDto keyRing,
            boolean vaultWritable,
            ClamAvStatusDto clamav,
            int pendingFlywayMigrations,
            long outboxBacklogCount,
            String lastBackupTimestamp,
            String checkedAtIst) {}
}
