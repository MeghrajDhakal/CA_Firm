package com.dbhattarai.firm.security;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Admin-only, audited, resumable, idempotent AES-256-GCM key rotation service.
 * Re-encrypts every encrypted DB PII column and every Document Vault blob under the
 * configured active key version without modifying HMAC blind-index columns.
 * Never logs plaintext values, ciphertexts, or key material.
 */
@Service
public class KeyRotationService {

    private static final Logger log = LoggerFactory.getLogger(KeyRotationService.class);

    private static final List<TableSpec> ENCRYPTED_TABLES = List.of(
            new TableSpec("clients", false,
                    List.of("name", "pan", "gstin", "phone", "email", "tan", "authorized_signatory")),
            new TableSpec("users", false, List.of("totp_secret")),
            new TableSpec("notification_outbox", false, List.of("recipient", "payload")),
            new TableSpec("engagements", false, List.of("notes")),
            new TableSpec("consultations", false,
                    List.of("client_name", "client_phone", "notes", "whatsapp_url")),
            new TableSpec("quick_callbacks", true, List.of("name", "phone"))
    );

    private final JdbcTemplate jdbcTemplate;
    private final PiiCryptoService piiCryptoService;
    private final AuditService auditService;
    private final TransactionTemplate transactionTemplate;
    private final Path storageDir;

    public KeyRotationService(
            JdbcTemplate jdbcTemplate,
            PiiCryptoService piiCryptoService,
            AuditService auditService,
            PlatformTransactionManager transactionManager,
            @Value("${app.vault.storage-dir}") String storageDirPath) {
        this.jdbcTemplate = jdbcTemplate;
        this.piiCryptoService = piiCryptoService;
        this.auditService = auditService;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.storageDir = Path.of(storageDirPath).toAbsolutePath().normalize();
    }

    @PreAuthorize("hasRole('ADMIN')")
    public KeyRotationReport rotateAll(boolean dryRun, int requestedBatchSize) {
        int batchSize = Math.max(1, requestedBatchSize);
        String targetVersion = piiCryptoService.getActiveKeyVersion();

        log.info("Starting key rotation scan: activeKeyVersion={}, dryRun={}, batchSize={}",
                targetVersion, dryRun, batchSize);

        Map<String, TableReport> tableReports = new LinkedHashMap<>();
        long totalRowsExamined = 0;
        long totalRowsRotated = 0;
        long totalRowsAlreadyCurrent = 0;

        for (TableSpec spec : ENCRYPTED_TABLES) {
            TableReport tr = rotateTable(spec, dryRun, batchSize);
            tableReports.put(spec.tableName(), tr);
            totalRowsExamined += tr.examined();
            totalRowsRotated += tr.rotated();
            totalRowsAlreadyCurrent += tr.alreadyCurrent();
        }

        TableReport blobReport = rotateVaultBlobs(dryRun, batchSize);

        String summary = String.format(
                "activeVersion=%s, dryRun=%s, dbRows(examined=%d, rotated=%d, current=%d), "
                        + "vaultBlobs(examined=%d, rotated=%d, current=%d)",
                targetVersion,
                dryRun,
                totalRowsExamined,
                totalRowsRotated,
                totalRowsAlreadyCurrent,
                blobReport.examined(),
                blobReport.rotated(),
                blobReport.alreadyCurrent());

        auditService.recordAs(
                "system-key-rotation",
                "SYSTEM",
                "KEY_ROTATION",
                "CRYPTO_KEY_RING",
                targetVersion,
                dryRun ? "DRY_RUN" : "SUCCESS",
                summary);

        log.info("Key rotation finished: {}", summary);

        return new KeyRotationReport(
                targetVersion,
                dryRun,
                totalRowsExamined,
                totalRowsRotated,
                totalRowsAlreadyCurrent,
                blobReport.examined(),
                blobReport.rotated(),
                blobReport.alreadyCurrent(),
                Map.copyOf(tableReports));
    }

    private TableReport rotateTable(TableSpec spec, boolean dryRun, int batchSize) {
        long examined = 0;
        long rotated = 0;
        long alreadyCurrent = 0;
        int batchNumber = 0;

        Object lastId = spec.stringPrimaryKey() ? "" : 0L;
        String selectCols = "id, " + String.join(", ", spec.columns());
        String selectSql = "SELECT " + selectCols + " FROM " + spec.tableName()
                + " WHERE id > ? ORDER BY id ASC LIMIT ?";
        String setClause = spec.columns().stream()
                .map(c -> c + " = ?")
                .reduce((a, b) -> a + ", " + b)
                .orElseThrow();
        String updateSql = "UPDATE " + spec.tableName() + " SET " + setClause + " WHERE id = ?";

        while (true) {
            final Object cursorId = lastId;
            BatchResult batch = transactionTemplate.execute(status -> {
                List<RowPayload> rows = jdbcTemplate.query(selectSql, (ResultSet rs, int rowNum) -> {
                    Object rowId = spec.stringPrimaryKey() ? rs.getString("id") : rs.getLong("id");
                    List<String> values = new ArrayList<>(spec.columns().size());
                    for (String col : spec.columns()) {
                        values.add(rs.getString(col));
                    }
                    return new RowPayload(rowId, values);
                }, cursorId, batchSize);

                if (rows.isEmpty()) {
                    return new BatchResult(cursorId, 0, 0, 0, true);
                }

                long bRotated = 0;
                long bCurrent = 0;
                List<Object[]> updateParams = new ArrayList<>();

                for (RowPayload row : rows) {
                    boolean rowChanged = false;
                    Object[] params = new Object[spec.columns().size() + 1];
                    for (int i = 0; i < spec.columns().size(); i++) {
                        String raw = row.values().get(i);
                        if (raw != null && piiCryptoService.needsReencryption(raw)) {
                            rowChanged = true;
                            params[i] = dryRun
                                    ? verifyDecryptOnly(raw)
                                    : piiCryptoService.rotateCiphertext(raw);
                        } else {
                            params[i] = raw;
                        }
                    }
                    params[spec.columns().size()] = row.id();

                    if (rowChanged) {
                        bRotated++;
                        if (!dryRun) {
                            updateParams.add(params);
                        }
                    } else {
                        bCurrent++;
                    }
                }

                if (!dryRun && !updateParams.isEmpty()) {
                    jdbcTemplate.batchUpdate(updateSql, updateParams);
                }

                Object nextCursor = rows.get(rows.size() - 1).id();
                boolean exhausted = rows.size() < batchSize;
                return new BatchResult(nextCursor, rows.size(), bRotated, bCurrent, exhausted);
            });

            if (batch == null || batch.examined() == 0) {
                break;
            }
            batchNumber++;
            examined += batch.examined();
            rotated += batch.rotated();
            alreadyCurrent += batch.alreadyCurrent();
            lastId = batch.lastId();

            log.info("Key rotation [{}] batch {}: examined={}, rotated={}, alreadyCurrent={}, dryRun={}",
                    spec.tableName(), batchNumber, batch.examined(), batch.rotated(),
                    batch.alreadyCurrent(), dryRun);

            if (batch.done()) {
                break;
            }
        }

        return new TableReport(examined, rotated, alreadyCurrent);
    }

    private TableReport rotateVaultBlobs(boolean dryRun, int batchSize) {
        long examined = 0;
        long rotated = 0;
        long alreadyCurrent = 0;
        int batchNumber = 0;
        long lastId = 0L;

        String sql = "SELECT id, storage_key, sha256_checksum FROM vault_documents "
                + "WHERE id > ? ORDER BY id ASC LIMIT ?";

        while (true) {
            final long cursorId = lastId;
            List<VaultRow> rows = jdbcTemplate.query(sql, (rs, rowNum) -> new VaultRow(
                    rs.getLong("id"),
                    rs.getString("storage_key"),
                    rs.getString("sha256_checksum")), cursorId, batchSize);

            if (rows.isEmpty()) {
                break;
            }

            long bRotated = 0;
            long bCurrent = 0;

            for (VaultRow row : rows) {
                Path blobPath = storageDir.resolve(row.storageKey()).normalize();
                if (!blobPath.startsWith(storageDir) || !Files.exists(blobPath)) {
                    throw new IllegalStateException(
                            "Vault document blob missing or outside storage directory for id=" + row.id());
                }

                byte[] storedBytes;
                try {
                    storedBytes = Files.readAllBytes(blobPath);
                } catch (IOException ex) {
                    throw new IllegalStateException("Failed to read vault blob for id=" + row.id(), ex);
                }

                if (!piiCryptoService.blobNeedsReencryption(storedBytes)) {
                    bCurrent++;
                    continue;
                }

                byte[] plaintext = piiCryptoService.decryptVersionedBlob(storedBytes);
                String actualSha = PiiCryptoService.sha256Hex(plaintext);
                if (row.sha256Checksum() != null && !row.sha256Checksum().equalsIgnoreCase(actualSha)) {
                    throw new IllegalStateException(
                            "Checksum verification failed before re-encrypting vault document id=" + row.id());
                }

                if (!dryRun) {
                    byte[] reencrypted = piiCryptoService.encryptVersionedBlob(plaintext);
                    writeAtomically(blobPath, reencrypted);
                }
                bRotated++;
            }

            batchNumber++;
            examined += rows.size();
            rotated += bRotated;
            alreadyCurrent += bCurrent;
            lastId = rows.get(rows.size() - 1).id();

            log.info("Key rotation [vault_documents] batch {}: examined={}, rotated={}, alreadyCurrent={}, dryRun={}",
                    batchNumber, rows.size(), bRotated, bCurrent, dryRun);

            if (rows.size() < batchSize) {
                break;
            }
        }

        return new TableReport(examined, rotated, alreadyCurrent);
    }

    private String verifyDecryptOnly(String rawCiphertext) {
        piiCryptoService.decrypt(rawCiphertext);
        return rawCiphertext;
    }

    private void writeAtomically(Path target, byte[] payload) {
        Path tmp = null;
        try {
            tmp = Files.createTempFile(storageDir, ".rotate-", ".tmp");
            Files.write(tmp, payload);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            tmp = null;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to atomically overwrite rotated vault blob", ex);
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (IOException ignored) {
                    // Best-effort cleanup
                }
            }
        }
    }

    private record TableSpec(String tableName, boolean stringPrimaryKey, List<String> columns) {}

    private record RowPayload(Object id, List<String> values) {}

    private record BatchResult(Object lastId, long examined, long rotated, long alreadyCurrent, boolean done) {}

    private record VaultRow(long id, String storageKey, String sha256Checksum) {}

    public record TableReport(long examined, long rotated, long alreadyCurrent) {}

    public record KeyRotationReport(
            String activeKeyVersion,
            boolean dryRun,
            long dbRowsExamined,
            long dbRowsRotated,
            long dbRowsAlreadyCurrent,
            long vaultBlobsExamined,
            long vaultBlobsRotated,
            long vaultBlobsAlreadyCurrent,
            Map<String, TableReport> tables) {}
}
