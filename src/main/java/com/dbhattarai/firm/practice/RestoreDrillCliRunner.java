package com.dbhattarai.firm.practice;

import com.dbhattarai.firm.portal.Client;
import com.dbhattarai.firm.portal.ClientRepository;
import com.dbhattarai.firm.portal.Task;
import com.dbhattarai.firm.portal.TaskRepository;
import com.dbhattarai.firm.portal.TaskStatus;
import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import com.dbhattarai.firm.security.AuditEventRepository;
import com.dbhattarai.firm.security.AuditService;
import com.dbhattarai.firm.security.MfaRecoveryCodeRepository;
import com.dbhattarai.firm.security.MfaRecoveryCodeService;
import com.dbhattarai.firm.security.PiiCryptoService;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * CLI helpers used exclusively by {@code deploy/restore-drill.sh} to seed sample encrypted records +
 * vault blob through the real application code path and verify restored database + vault integrity.
 */
public final class RestoreDrillCliRunner {

    private RestoreDrillCliRunner() {
    }

    @Component
    @ConditionalOnProperty(name = "app.seed-restore-drill", havingValue = "true")
    public static class SeedRunner implements CommandLineRunner {

        private static final Logger log = LoggerFactory.getLogger(SeedRunner.class);

        private final UserRepository userRepository;
        private final MfaRecoveryCodeService recoveryCodeService;
        private final ClientRepository clientRepository;
        private final TaskRepository taskRepository;
        private final DocumentVaultService documentVaultService;
        private final AuditService auditService;
        private final PasswordEncoder passwordEncoder;
        private final ConfigurableApplicationContext context;
        private final String outputFile;
        private final boolean exitAfterRun;

        public SeedRunner(
                UserRepository userRepository,
                MfaRecoveryCodeService recoveryCodeService,
                ClientRepository clientRepository,
                TaskRepository taskRepository,
                DocumentVaultService documentVaultService,
                AuditService auditService,
                PasswordEncoder passwordEncoder,
                ConfigurableApplicationContext context,
                @Value("${app.restore-drill.output-file:}") String outputFile,
                @Value("${app.restore-drill.exit-after-run:true}") boolean exitAfterRun) {
            this.userRepository = userRepository;
            this.recoveryCodeService = recoveryCodeService;
            this.clientRepository = clientRepository;
            this.taskRepository = taskRepository;
            this.documentVaultService = documentVaultService;
            this.auditService = auditService;
            this.passwordEncoder = passwordEncoder;
            this.context = context;
            this.outputFile = outputFile;
            this.exitAfterRun = exitAfterRun;
        }

        @Override
        public void run(String... args) throws IOException {
            User admin = userRepository.findByUsernameIgnoreCase("drill.partner")
                    .orElseGet(() -> userRepository.save(new User(
                            "drill.partner",
                            passwordEncoder.encode("DrillTemporaryPass#2026"),
                            "Drill Partner",
                            "ROLE_ADMIN",
                            true)));

            recoveryCodeService.generateAndReplaceCodes(admin);

            Client client = clientRepository.save(new Client(
                    "Drill Tea Co Ltd",
                    "AABCD9999K",
                    "18AABCD9999K1Z1",
                    "+91 98640 99999",
                    "drill@example.invalid",
                    "guwahati"));

            Task task = new Task();
            task.setTitle("Restore Drill Sec 44AB Engagement");
            task.setClient(client);
            task.setAssignedTo(admin);
            task.setStatus(TaskStatus.PENDING);
            task.setDeadline(LocalDate.of(2026, 12, 31));
            task.setAmount(new BigDecimal("10000.00"));
            taskRepository.save(task);

            byte[] samplePdf = "%PDF-1.4\n%Restore Drill Verified Payload\n1 0 obj\n<< /Type /Catalog >>\nendobj\n"
                    .getBytes(StandardCharsets.US_ASCII);
            String expectedSha = PiiCryptoService.sha256Hex(samplePdf);
            documentVaultService.storeSystemDrillDocument(
                    client.getId(), admin.getId(), "restore-drill-sample.pdf", "application/pdf", samplePdf);

            auditService.recordAs("drill-cli", "SYSTEM", "RESTORE_DRILL_SEEDED", "SYSTEM",
                    "drill", "SUCCESS", "Seeded sample encrypted records and vault document");

            if (outputFile != null && !outputFile.isBlank()) {
                String content = "EXPECTED_VAULT_SHA256=" + expectedSha + "\n";
                Files.writeString(Path.of(outputFile), content, StandardCharsets.UTF_8);
            }
            log.info("Restore drill seed completed cleanly (vaultSha256={}).", expectedSha);

            if (exitAfterRun) {
                Thread t = new Thread(() -> SpringApplication.exit(context, () -> 0), "drill-seed-exit");
                t.setDaemon(false);
                t.start();
            }
        }
    }

    @Component
    @ConditionalOnProperty(name = "app.verify-restore-drill", havingValue = "true")
    public static class VerifyRunner implements CommandLineRunner {

        private static final Logger log = LoggerFactory.getLogger(VerifyRunner.class);

        private final UserRepository userRepository;
        private final MfaRecoveryCodeRepository recoveryCodeRepository;
        private final AuditEventRepository auditEventRepository;
        private final ClientRepository clientRepository;
        private final TaskRepository taskRepository;
        private final VaultDocumentRepository vaultDocumentRepository;
        private final PiiCryptoService piiCryptoService;
        private final ConfigurableApplicationContext context;
        private final Path storageDir;
        private final String expectedVaultSha256;
        private final boolean exitAfterRun;

        public VerifyRunner(
                UserRepository userRepository,
                MfaRecoveryCodeRepository recoveryCodeRepository,
                AuditEventRepository auditEventRepository,
                ClientRepository clientRepository,
                TaskRepository taskRepository,
                VaultDocumentRepository vaultDocumentRepository,
                PiiCryptoService piiCryptoService,
                ConfigurableApplicationContext context,
                @Value("${app.vault.storage-dir}") String storageDirPath,
                @Value("${app.restore-drill.expected-vault-sha256:}") String expectedVaultSha256,
                @Value("${app.restore-drill.exit-after-run:true}") boolean exitAfterRun) {
            this.userRepository = userRepository;
            this.recoveryCodeRepository = recoveryCodeRepository;
            this.auditEventRepository = auditEventRepository;
            this.clientRepository = clientRepository;
            this.taskRepository = taskRepository;
            this.vaultDocumentRepository = vaultDocumentRepository;
            this.piiCryptoService = piiCryptoService;
            this.context = context;
            this.storageDir = Path.of(storageDirPath).toAbsolutePath().normalize();
            this.expectedVaultSha256 = expectedVaultSha256 != null ? expectedVaultSha256.trim() : "";
            this.exitAfterRun = exitAfterRun;
        }

        @Override
        public void run(String... args) throws IOException {
            long usersCount = userRepository.count();
            long recoveryCount = recoveryCodeRepository.count();
            long auditCount = auditEventRepository.count();
            long clientsCount = clientRepository.count();
            long tasksCount = taskRepository.count();
            List<VaultDocument> docs = vaultDocumentRepository.findAll();

            if (usersCount == 0 || recoveryCount == 0 || auditCount == 0 || clientsCount == 0
                    || tasksCount == 0 || docs.isEmpty()) {
                throw new IllegalStateException(String.format(
                        "Restore verification failed: missing restored records (users=%d, recovery=%d, "
                                + "audit=%d, clients=%d, tasks=%d, vaultDocs=%d)",
                        usersCount, recoveryCount, auditCount, clientsCount, tasksCount, docs.size()));
            }

            List<Client> clients = clientRepository.findAll();
            for (Client client : clients) {
                if (client.getName() == null || client.getName().isBlank() || client.getPhone() == null) {
                    throw new IllegalStateException("Restored client PII failed decryption check");
                }
            }

            boolean matchedExpectedSha = expectedVaultSha256.isEmpty();
            for (VaultDocument doc : docs) {
                Path blobPath = storageDir.resolve(doc.getStorageKey()).normalize();
                if (!blobPath.startsWith(storageDir) || !Files.exists(blobPath)) {
                    throw new IllegalStateException("Restored vault blob missing: " + doc.getStorageKey());
                }
                byte[] encrypted = Files.readAllBytes(blobPath);
                byte[] decrypted = piiCryptoService.decryptVersionedBlob(encrypted);
                String actualSha = PiiCryptoService.sha256Hex(decrypted);
                if (!Objects.equals(doc.getSha256Checksum(), actualSha)) {
                    throw new IllegalStateException(
                            "Restored vault SHA-256 mismatch for document id=" + doc.getId());
                }
                if (!expectedVaultSha256.isEmpty() && expectedVaultSha256.equalsIgnoreCase(actualSha)) {
                    matchedExpectedSha = true;
                }
            }

            if (!matchedExpectedSha) {
                throw new IllegalStateException(
                        "No restored vault document matched expected SHA-256: " + expectedVaultSha256);
            }

            log.info("Restore verification succeeded: users={}, recoveryCodes={}, auditEvents={}, clients={}, "
                            + "tasks={}, vaultDocs={}",
                    usersCount, recoveryCount, auditCount, clientsCount, tasksCount, docs.size());

            if (exitAfterRun) {
                Thread t = new Thread(() -> SpringApplication.exit(context, () -> 0), "drill-verify-exit");
                t.setDaemon(false);
                t.start();
            }
        }
    }
}
