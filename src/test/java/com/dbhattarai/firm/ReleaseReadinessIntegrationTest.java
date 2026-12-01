package com.dbhattarai.firm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.dbhattarai.firm.billing.InvoiceRepository;
import com.dbhattarai.firm.config.DatabaseUrlEnvironmentPostProcessor;
import com.dbhattarai.firm.config.DemoPortfolioSeeder;
import com.dbhattarai.firm.config.ProductionSafetyValidator;
import com.dbhattarai.firm.portal.Client;
import com.dbhattarai.firm.portal.ClientRepository;
import com.dbhattarai.firm.portal.Task;
import com.dbhattarai.firm.portal.TaskRepository;
import com.dbhattarai.firm.portal.TaskStatus;
import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import com.dbhattarai.firm.practice.DocumentVaultService;
import com.dbhattarai.firm.practice.Engagement;
import com.dbhattarai.firm.practice.EngagementRepository;
import com.dbhattarai.firm.practice.EngagementStatus;
import com.dbhattarai.firm.practice.MalwareScanner;
import com.dbhattarai.firm.practice.NotificationOutbox;
import com.dbhattarai.firm.practice.NotificationOutboxRepository;
import com.dbhattarai.firm.practice.PracticeAreaCode;
import com.dbhattarai.firm.practice.RestoreDrillCliRunner;
import com.dbhattarai.firm.practice.UdinRepository;
import com.dbhattarai.firm.practice.VaultDocument;
import com.dbhattarai.firm.practice.VaultDocumentRepository;
import com.dbhattarai.firm.publicsite.entity.Consultation;
import com.dbhattarai.firm.publicsite.entity.QuickCallback;
import com.dbhattarai.firm.publicsite.repository.ConsultationRepository;
import com.dbhattarai.firm.publicsite.repository.QuickCallbackRepository;
import com.dbhattarai.firm.security.AuditEvent;
import com.dbhattarai.firm.security.AuditEventRepository;
import com.dbhattarai.firm.security.AuditService;
import com.dbhattarai.firm.security.KeyRotationRunner;
import com.dbhattarai.firm.security.KeyRotationService;
import com.dbhattarai.firm.security.MfaRecoveryCodeRepository;
import com.dbhattarai.firm.security.PiiCryptoService;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;

/**
 * Release-readiness verification suite covering key rotation (v1 -> v2 + idempotency + HMAC parity),
 * production fail-fast validators, admin system-status diagnostics, CERT-In audit CSV export,
 * and log PII/secret non-leakage assertions.
 */
class ReleaseReadinessIntegrationTest extends AbstractIntegrationTest {

    private static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");

    @Autowired private UserRepository userRepository;
    @Autowired private MfaRecoveryCodeRepository recoveryCodeRepository;
    @Autowired private ClientRepository clientRepository;
    @Autowired private TaskRepository taskRepository;
    @Autowired private EngagementRepository engagementRepository;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private UdinRepository udinRepository;
    @Autowired private VaultDocumentRepository vaultDocumentRepository;
    @Autowired private NotificationOutboxRepository outboxRepository;
    @Autowired private ConsultationRepository consultationRepository;
    @Autowired private QuickCallbackRepository quickCallbackRepository;
    @Autowired private AuditEventRepository auditEventRepository;
    @Autowired private AuditService auditService;
    @Autowired private KeyRotationService springKeyRotationService;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private PiiCryptoService springCryptoService;
    @Autowired private DocumentVaultService documentVaultService;
    @Autowired private ConfigurableApplicationContext applicationContext;

    @Value("${app.vault.storage-dir}")
    private String vaultStorageDir;

    private User adminUser;
    private User employeeUser;
    private Client client;

    @BeforeEach
    void resetDatabase() {
        outboxRepository.deleteAll();
        vaultDocumentRepository.deleteAll();
        udinRepository.deleteAll();
        engagementRepository.deleteAll();
        invoiceRepository.deleteAll();
        taskRepository.deleteAll();
        recoveryCodeRepository.deleteAll();
        userRepository.deleteAll();
        clientRepository.deleteAll();
        consultationRepository.deleteAll();
        quickCallbackRepository.deleteAll();
        auditEventRepository.deleteAll();

        adminUser = userRepository.save(new User(
                "partner.admin", passwordEncoder.encode("AdminPass#2026"), "CA Deepak Bhattarai", "ROLE_ADMIN"));
        employeeUser = userRepository.save(new User(
                "associate.one", passwordEncoder.encode("StaffPass#2026"), "Ananya Das", "ROLE_EMPLOYEE"));
        client = clientRepository.save(new Client(
                "Brahmaputra Tea Estates Pvt Ltd",
                "AABCB1234F",
                "18AABCB1234F1Z5",
                "+91 98640 11223",
                "accounts@brahmaputratea.in",
                "guwahati"));
    }

    @Test
    void keyRotationReencryptsAllTablesAndVaultBlobsIdempotentlyWhilePreservingHmac(@TempDir Path tempVaultDir)
            throws Exception {
        // Non-admin callers cannot invoke Spring-managed KeyRotationService directly
        assertThatThrownBy(() -> springKeyRotationService.rotateAll(true, 10))
                .isInstanceOfAny(AuthenticationException.class, AccessDeniedException.class);

        // Start from a clean database without default-dev-key encrypted rows so isolated v1/v2 ring owns all rows
        jdbcTemplate.execute("TRUNCATE TABLE notification_outbox, vault_documents, udin_records, engagements, "
                + "invoices, tasks, mfa_recovery_codes, consultations, quick_callbacks, clients, users, audit_events "
                + "RESTART IDENTITY CASCADE");

        try {
            User baseEmp = userRepository.save(new User(
                    "rot.emp", passwordEncoder.encode("StaffPass#2026"), "Rot Associate", "ROLE_EMPLOYEE"));
            User baseAdmin = userRepository.save(new User(
                    "rot.admin", passwordEncoder.encode("AdminPass#2026"), "Rot Admin", "ROLE_ADMIN"));

            String k1 = randomAesKeyBase64();
            String k2 = randomAesKeyBase64();
            String pepper = "release-rotation-hmac-pepper";

            PiiCryptoService v1Crypto = new PiiCryptoService(k1, "v1:" + k1, "v1", pepper, false);
            PiiCryptoService ringV2Crypto = new PiiCryptoService(k2, "v1:" + k1 + ",v2:" + k2, "v2", pepper, false);
            PiiCryptoService v2OnlyCrypto = new PiiCryptoService(k2, "v2:" + k2, "v2", pepper, false);

            // Create records across EVERY encrypted table using explicit v1 ciphertexts and HMACs
            String clientNamePlain = "North East Organics LLP";
            String clientPanPlain = "AABFN4321K";
            String clientGstinPlain = "18AABFN4321K1Z8";
            String clientPhonePlain = "+91 98640 55511";
            String clientEmailPlain = "tax@neorganics.in";
            String clientTanPlain = "SHLN00421A";
            String clientSigPlain = "R. Goswami";
            String clientPanHmacBefore = v1Crypto.hmacSha256(clientPanPlain);
            String clientPhoneHmacBefore = v1Crypto.hmacSha256(clientPhonePlain);

            jdbcTemplate.update(
                    "INSERT INTO clients (name, pan, gstin, phone, email, pan_hmac, phone_hmac, office_hub, tan, authorized_signatory) "
                            + "VALUES (?, ?, ?, ?, ?, ?, ?, 'guwahati', ?, ?)",
                    v1Crypto.encrypt(clientNamePlain),
                    v1Crypto.encrypt(clientPanPlain),
                    v1Crypto.encrypt(clientGstinPlain),
                    v1Crypto.encrypt(clientPhonePlain),
                    v1Crypto.encrypt(clientEmailPlain),
                    clientPanHmacBefore,
                    clientPhoneHmacBefore,
                    v1Crypto.encrypt(clientTanPlain),
                    v1Crypto.encrypt(clientSigPlain));
            Long rotClientId = jdbcTemplate.queryForObject(
                    "SELECT id FROM clients WHERE pan_hmac = ?", Long.class, clientPanHmacBefore);

            String totpSecretPlain = "JBSWY3DPEHPK3PXP";
            jdbcTemplate.update(
                    "INSERT INTO users (username, password_hash, full_name, role, enabled, mfa_enabled, totp_secret) "
                            + "VALUES ('v1.staff', '{argon2}$stub', 'V1 Staff', 'ROLE_EMPLOYEE', TRUE, TRUE, ?)",
                    v1Crypto.encrypt(totpSecretPlain));

            String outboxRecipientPlain = "staff@example.invalid";
            String outboxPayloadPlain = "Statutory deadline reminder";
            jdbcTemplate.update(
                    "INSERT INTO notification_outbox (channel, recipient, subject, payload, status) "
                            + "VALUES ('EMAIL', ?, 'Test Reminder', ?, 'PENDING')",
                    v1Crypto.encrypt(outboxRecipientPlain),
                    v1Crypto.encrypt(outboxPayloadPlain));

            String engagementNotesPlain = "Form 3CD clause 44 verification pending";
            jdbcTemplate.update(
                    "INSERT INTO engagements (client_id, title, practice_area, fiscal_year, status, assigned_to_id, notes) "
                            + "VALUES (?, 'Tax Audit V1', 'TAX_AUDIT_44AB', 'FY 2025-26', 'NOT_STARTED', ?, ?)",
                    rotClientId, baseEmp.getId(), v1Crypto.encrypt(engagementNotesPlain));

            String consultNamePlain = "Pranjal Saikia";
            String consultPhonePlain = "+91 94350 77889";
            String consultNotesPlain = "GST LUT filing assistance";
            String consultWaPlain = "https://wa.me/918798478199?text=hello";
            String consultPhoneHmacBefore = v1Crypto.hmacSha256(consultPhonePlain);
            jdbcTemplate.update(
                    "INSERT INTO consultations (booking_id, client_name, client_phone, phone_hmac, practice_area, office, mode, notes, whatsapp_url) "
                            + "VALUES ('DBC-2026-V199', ?, ?, ?, 'gst', 'guwahati', 'in_person', ?, ?)",
                    v1Crypto.encrypt(consultNamePlain),
                    v1Crypto.encrypt(consultPhonePlain),
                    consultPhoneHmacBefore,
                    v1Crypto.encrypt(consultNotesPlain),
                    v1Crypto.encrypt(consultWaPlain));

            String callbackId = "CB-V1-ROT-0001";
            String callbackNamePlain = "Maitrayee Kalita";
            String callbackPhonePlain = "+91 97060 33445";
            String callbackPhoneHmacBefore = v1Crypto.hmacSha256(callbackPhonePlain);
            jdbcTemplate.update(
                    "INSERT INTO quick_callbacks (id, name, phone, phone_hmac, topic, is_priority) "
                            + "VALUES (?, ?, ?, ?, 'TDS Compliance', TRUE)",
                    callbackId,
                    v1Crypto.encrypt(callbackNamePlain),
                    v1Crypto.encrypt(callbackPhonePlain),
                    callbackPhoneHmacBefore);

            // Encrypt sample vault blob under v1 (small batchSize=2 exercises batched cursor logic)
            byte[] pdfBytes = "%PDF-1.4\n%KeyRotationVaultPayload\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);
            String storageKey = "rot-v1-doc.enc";
            Files.write(tempVaultDir.resolve(storageKey), v1Crypto.encryptVersionedBlob(pdfBytes));
            jdbcTemplate.update(
                    "INSERT INTO vault_documents (client_id, original_filename, content_type, byte_size, sha256_checksum, storage_key, uploaded_by_id, retention_until) "
                            + "VALUES (?, 'audit-workpaper.pdf', 'application/pdf', ?, ?, ?, ?, ?)",
                    rotClientId,
                    pdfBytes.length,
                    PiiCryptoService.sha256Hex(pdfBytes),
                    storageKey,
                    baseAdmin.getId(),
                    LocalDate.now(IST_ZONE).plusYears(8));

            // 1) Dry run under v2 key ring leaves ciphertext untouched
            KeyRotationService v2RotationService = new KeyRotationService(
                    jdbcTemplate, ringV2Crypto, auditService, transactionManager, tempVaultDir.toString());

            KeyRotationService.KeyRotationReport dryReport = v2RotationService.rotateAll(true, 2);
            assertThat(dryReport.dryRun()).isTrue();
            assertThat(dryReport.dbRowsRotated()).isGreaterThanOrEqualTo(6);
            assertThat(dryReport.vaultBlobsRotated()).isGreaterThanOrEqualTo(1);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT name FROM clients WHERE id = ?", String.class, rotClientId)).startsWith("v1:");
            assertThat(ringV2Crypto.extractBlobKeyVersion(Files.readAllBytes(tempVaultDir.resolve(storageKey))))
                    .contains("v1");

            // 2) Live run via KeyRotationRunner rotates all v1 rows + blobs to v2 (exitAfterRun=false)
            KeyRotationRunner runner = new KeyRotationRunner(v2RotationService, applicationContext, false, 2, false);
            runner.run();

            // Raw DB columns & vault blob must now all carry v2 prefix
            Map<String, Object> rawClient = jdbcTemplate.queryForMap(
                    "SELECT name, pan, gstin, phone, email, pan_hmac, phone_hmac, tan, authorized_signatory FROM clients WHERE id = ?",
                    rotClientId);
            assertThat((String) rawClient.get("name")).startsWith("v2:");
            assertThat((String) rawClient.get("pan")).startsWith("v2:");
            assertThat((String) rawClient.get("gstin")).startsWith("v2:");
            assertThat((String) rawClient.get("phone")).startsWith("v2:");
            assertThat((String) rawClient.get("email")).startsWith("v2:");
            assertThat((String) rawClient.get("tan")).startsWith("v2:");
            assertThat((String) rawClient.get("authorized_signatory")).startsWith("v2:");

            // HMAC blind indexes MUST remain valid and untouched
            assertThat(rawClient.get("pan_hmac")).isEqualTo(clientPanHmacBefore);
            assertThat(rawClient.get("phone_hmac")).isEqualTo(clientPhoneHmacBefore);
            assertThat(v2OnlyCrypto.hmacSha256(clientPanPlain)).isEqualTo(clientPanHmacBefore);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT phone_hmac FROM consultations WHERE booking_id = 'DBC-2026-V199'", String.class))
                    .isEqualTo(consultPhoneHmacBefore);
            assertThat(jdbcTemplate.queryForObject(
                    "SELECT phone_hmac FROM quick_callbacks WHERE id = ?", String.class, callbackId))
                    .isEqualTo(callbackPhoneHmacBefore);

            // 3) Drop v1 completely from key ring (v2OnlyCrypto) and confirm everything still decrypts!
            assertThat(v2OnlyCrypto.decrypt((String) rawClient.get("name"))).isEqualTo(clientNamePlain);
            assertThat(v2OnlyCrypto.decrypt((String) rawClient.get("pan"))).isEqualTo(clientPanPlain);
            assertThat(v2OnlyCrypto.decrypt((String) rawClient.get("tan"))).isEqualTo(clientTanPlain);
            assertThat(v2OnlyCrypto.decrypt((String) rawClient.get("authorized_signatory"))).isEqualTo(clientSigPlain);

            String rotTotp = jdbcTemplate.queryForObject(
                    "SELECT totp_secret FROM users WHERE username = 'v1.staff'", String.class);
            assertThat(rotTotp).startsWith("v2:");
            assertThat(v2OnlyCrypto.decrypt(rotTotp)).isEqualTo(totpSecretPlain);

            Map<String, Object> rawOutbox = jdbcTemplate.queryForMap(
                    "SELECT recipient, payload FROM notification_outbox WHERE subject = 'Test Reminder'");
            assertThat((String) rawOutbox.get("recipient")).startsWith("v2:");
            assertThat(v2OnlyCrypto.decrypt((String) rawOutbox.get("recipient"))).isEqualTo(outboxRecipientPlain);
            assertThat(v2OnlyCrypto.decrypt((String) rawOutbox.get("payload"))).isEqualTo(outboxPayloadPlain);

            String rotEngNotes = jdbcTemplate.queryForObject(
                    "SELECT notes FROM engagements WHERE client_id = ?", String.class, rotClientId);
            assertThat(rotEngNotes).startsWith("v2:");
            assertThat(v2OnlyCrypto.decrypt(rotEngNotes)).isEqualTo(engagementNotesPlain);

            Map<String, Object> rawConsult = jdbcTemplate.queryForMap(
                    "SELECT client_name, client_phone, notes, whatsapp_url FROM consultations WHERE booking_id = 'DBC-2026-V199'");
            assertThat((String) rawConsult.get("client_name")).startsWith("v2:");
            assertThat(v2OnlyCrypto.decrypt((String) rawConsult.get("client_name"))).isEqualTo(consultNamePlain);
            assertThat(v2OnlyCrypto.decrypt((String) rawConsult.get("whatsapp_url"))).isEqualTo(consultWaPlain);

            Map<String, Object> rawCallback = jdbcTemplate.queryForMap(
                    "SELECT name, phone FROM quick_callbacks WHERE id = ?", callbackId);
            assertThat((String) rawCallback.get("name")).startsWith("v2:");
            assertThat(v2OnlyCrypto.decrypt((String) rawCallback.get("name"))).isEqualTo(callbackNamePlain);
            assertThat(v2OnlyCrypto.decrypt((String) rawCallback.get("phone"))).isEqualTo(callbackPhonePlain);

            byte[] rotatedBlob = Files.readAllBytes(tempVaultDir.resolve(storageKey));
            assertThat(v2OnlyCrypto.extractBlobKeyVersion(rotatedBlob)).contains("v2");
            assertThat(v2OnlyCrypto.decryptVersionedBlob(rotatedBlob)).isEqualTo(pdfBytes);

            // 4) Second rotation run is an idempotent no-op
            KeyRotationService.KeyRotationReport secondRun = v2RotationService.rotateAll(false, 2);
            assertThat(secondRun.dbRowsRotated()).isZero();
            assertThat(secondRun.vaultBlobsRotated()).isZero();
            assertThat(secondRun.dbRowsAlreadyCurrent()).isEqualTo(secondRun.dbRowsExamined());
            assertThat(secondRun.vaultBlobsAlreadyCurrent()).isEqualTo(secondRun.vaultBlobsExamined());

            assertThat(auditEventRepository.findAll())
                    .extracting(AuditEvent::getAction)
                    .contains("KEY_ROTATION");
        } finally {
            // Purge isolated v2-key rows via raw SQL so JPA AttributeConverters in other tests only see default test key
            jdbcTemplate.execute("TRUNCATE TABLE notification_outbox, vault_documents, udin_records, engagements, "
                    + "invoices, tasks, mfa_recovery_codes, consultations, quick_callbacks, clients, users, audit_events "
                    + "RESTART IDENTITY CASCADE");
        }
    }

    @Test
    void restoreDrillSeedAndVerifyWorkEndToEnd(@TempDir Path drillDir) throws Exception {
        // Exercise the exact SeedRunner + VerifyRunner code paths used by deploy/restore-drill.sh
        Path vaultDir = Files.createDirectories(drillDir.resolve("vault"));
        Path expectedProps = drillDir.resolve("expected.properties");

        DocumentVaultService vaultService = new DocumentVaultService(
                vaultDocumentRepository,
                clientRepository,
                engagementRepository,
                userRepository,
                springCryptoService,
                auditService,
                new MalwareScanner(false, "127.0.0.1", 3310, 1000),
                vaultDir.toString());

        RestoreDrillCliRunner.SeedRunner seedRunner = new RestoreDrillCliRunner.SeedRunner(
                userRepository,
                applicationContext.getBean(com.dbhattarai.firm.security.MfaRecoveryCodeService.class),
                clientRepository,
                taskRepository,
                vaultService,
                auditService,
                passwordEncoder,
                applicationContext,
                expectedProps.toString(),
                false);
        seedRunner.run();

        String propsContent = Files.readString(expectedProps, StandardCharsets.UTF_8);
        String expectedSha = propsContent.replace("EXPECTED_VAULT_SHA256=", "").trim();
        assertThat(expectedSha).hasSize(64);
        assertThat(recoveryCodeRepository.count()).isGreaterThanOrEqualTo(10);
        assertThat(auditEventRepository.count()).isGreaterThanOrEqualTo(1);
        assertThat(vaultDocumentRepository.count()).isGreaterThanOrEqualTo(1);

        RestoreDrillCliRunner.VerifyRunner verifyRunner = new RestoreDrillCliRunner.VerifyRunner(
                userRepository,
                recoveryCodeRepository,
                auditEventRepository,
                clientRepository,
                taskRepository,
                vaultDocumentRepository,
                springCryptoService,
                applicationContext,
                vaultDir.toString(),
                expectedSha,
                false);
        verifyRunner.run();
    }

    @Test
    void productionSafetyValidatorFailsFastOnEveryUnsafeSetting() throws Exception {
        String tmpDir = System.getProperty("java.io.tmpdir");
        Path safeVaultDir = Files.createDirectories(
                Path.of("target", "test-prod-vault-" + System.nanoTime()).toAbsolutePath());
        MalwareScanner disabledScanner = new MalwareScanner(false, "127.0.0.1", 3310, 500);

        try {
            // Valid baseline (outside java.io.tmpdir) passes cleanly
            ProductionSafetyValidator validValidator = new ProductionSafetyValidator(
                    "https://dbhattarai.co.in,https://www.dbhattarai.co.in",
                    true,
                    safeVaultDir.toString(),
                    "V3ryStr0ng!ProdBoot#9876",
                    disabledScanner);
            validValidator.validate();

            // 1) CORS localhost or *
            assertThatThrownBy(() -> new ProductionSafetyValidator(
                    "http://localhost:3000", true, safeVaultDir.toString(), "", disabledScanner).validate())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("localhost");
            assertThatThrownBy(() -> new ProductionSafetyValidator(
                    "*", true, safeVaultDir.toString(), "", disabledScanner).validate())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("*");

            // 2) Session cookie secure=false
            assertThatThrownBy(() -> new ProductionSafetyValidator(
                    "https://dbhattarai.co.in", false, safeVaultDir.toString(), "", disabledScanner).validate())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("secure");

            // 3) Vault dir under java.io.tmpdir
            assertThatThrownBy(() -> new ProductionSafetyValidator(
                    "https://dbhattarai.co.in", true,
                    Path.of(tmpDir, "bad-prod-vault").toString(), "", disabledScanner).validate())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("java.io.tmpdir");

            // 4) Weak/default bootstrap password (never echoed in exception message)
            assertThatThrownBy(() -> new ProductionSafetyValidator(
                    "https://dbhattarai.co.in", true, safeVaultDir.toString(),
                    "changeme12345", disabledScanner).validate())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("weak or default")
                    .hasMessageNotContaining("changeme12345");

            // 5) ClamAV enabled but unreachable fails; reachable mock clamd passes
            int closedPort;
            try (ServerSocket tmpSocket = new ServerSocket(0)) {
                closedPort = tmpSocket.getLocalPort();
            }
            MalwareScanner unreachableScanner = new MalwareScanner(true, "127.0.0.1", closedPort, 300);
            assertThatThrownBy(() -> new ProductionSafetyValidator(
                    "https://dbhattarai.co.in", true, safeVaultDir.toString(), "", unreachableScanner).validate())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("ClamAV");

            try (ServerSocket mockClamd = new ServerSocket(0)) {
                Thread responder = new Thread(() -> {
                    try (Socket clientSock = mockClamd.accept();
                         OutputStream out = clientSock.getOutputStream()) {
                        out.write("PONG\0".getBytes(StandardCharsets.US_ASCII));
                        out.flush();
                    } catch (IOException ignored) {
                        // Best-effort mock teardown
                    }
                });
                responder.start();
                MalwareScanner liveScanner = new MalwareScanner(true, "127.0.0.1", mockClamd.getLocalPort(), 1000);
                new ProductionSafetyValidator(
                        "https://dbhattarai.co.in", true, safeVaultDir.toString(), "", liveScanner).validate();
                responder.join(2000);
            }
        } finally {
            Files.deleteIfExists(safeVaultDir);
        }
    }

    @Test
    void systemStatusAndMinimalPublicHealthRespectSecurityBoundaries() throws Exception {
        // Public /health remains minimal with zero internal leaks
        MvcResult publicHealth = mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("healthy"))
                .andReturn();
        String publicBody = publicHealth.getResponse().getContentAsString();
        assertThat(publicBody)
                .doesNotContain("keyRing")
                .doesNotContain("pendingFlywayMigrations")
                .doesNotContain("vaultWritable")
                .doesNotContain("jdbc:");

        // Unauthenticated & EMPLOYEE denied on /api/portal/system-status
        mockMvc.perform(get("/api/portal/system-status"))
                .andExpect(status().isUnauthorized());

        MockHttpSession empSession = authenticateWithMfa(employeeUser, "StaffPass#2026", "198.51.100.201");
        mockMvc.perform(get("/api/portal/system-status").session(empSession))
                .andExpect(status().isForbidden());

        // Write backup timestamp marker file in configured vault dir
        Path vaultPath = Path.of(vaultStorageDir);
        Files.createDirectories(vaultPath);
        Path marker = vaultPath.resolve(".last-backup-timestamp");
        Files.writeString(marker, "2026-11-30T02:15:00Z\n", StandardCharsets.UTF_8);

        // Queue one PENDING outbox row
        outboxRepository.deleteAll();
        NotificationOutbox outbox = new NotificationOutbox();
        outbox.setChannel("EMAIL");
        outbox.setRecipient("ops@example.invalid");
        outbox.setSubject("Status Backlog Check");
        outbox.setPayload("Pending item");
        outbox.setStatus("PENDING");
        outboxRepository.save(outbox);

        try {
            MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.202");
            MvcResult res = mockMvc.perform(get("/api/portal/system-status").session(adminSession))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.dbReachable").value(true))
                    .andExpect(jsonPath("$.keyRing.loaded").value(true))
                    .andExpect(jsonPath("$.keyRing.activeVersion").value("v1"))
                    .andExpect(jsonPath("$.keyRing.versions[0]").value("v1"))
                    .andExpect(jsonPath("$.vaultWritable").value(true))
                    .andExpect(jsonPath("$.clamav.enabled").value(false))
                    .andExpect(jsonPath("$.clamav.status").value("DISABLED"))
                    .andExpect(jsonPath("$.pendingFlywayMigrations").value(0))
                    .andExpect(jsonPath("$.outboxBacklogCount").value(1))
                    .andExpect(jsonPath("$.lastBackupTimestamp").value("2026-11-30T02:15:00Z"))
                    .andReturn();

            JsonNode root = objectMapper.readTree(res.getResponse().getContentAsString());
            assertThat(root.path("keyRing").size()).isEqualTo(3);
        } finally {
            Files.deleteIfExists(marker);
        }
    }

    @Test
    void auditExportIsAdminOnlyFilteredAuditedAndDisallowsDelete() throws Exception {
        MockHttpSession empSession = authenticateWithMfa(employeeUser, "StaffPass#2026", "198.51.100.203");
        mockMvc.perform(get("/api/portal/audit-events/export").session(empSession))
                .andExpect(status().isForbidden());

        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.204");
        LocalDate todayIst = LocalDate.now(IST_ZONE);

        MvcResult exportRes = mockMvc.perform(get("/api/portal/audit-events/export")
                        .param("from", todayIst.toString())
                        .param("to", todayIst.toString())
                        .session(adminSession))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/csv"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"audit-events-export.csv\""))
                .andReturn();

        String csv = exportRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv)
                .contains("id,occurred_at_ist,actor_username,actor_role,ip_hash,action,resource_type,resource_id,outcome,details")
                .contains("MFA_VERIFIED");

        // Export action itself must be recorded in immutable audit log
        assertThat(auditEventRepository.findAll())
                .extracting(AuditEvent::getAction)
                .contains("AUDIT_EVENTS_EXPORTED");

        // Reversed range returns JSON 400
        mockMvc.perform(get("/api/portal/audit-events/export")
                        .param("from", "2026-12-31")
                        .param("to", "2026-01-01")
                        .session(adminSession))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));

        // Deletes are never permitted through the app
        mockMvc.perform(delete("/api/portal/audit-events").session(adminSession).with(csrf()))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void applicationLogsNeverExposePiiPasswordsSecretsRecoveryCodesOrRawIps() throws Exception {
        Logger rootLogger = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        rootLogger.addAppender(appender);

        String canaryIpBooking = "203.0.113.88";
        String canaryIpPortal = "198.51.100.210";
        String canaryClientName = "CanaryAaravBaruah";
        String canaryPhone = "+91 98111 77665";
        String canaryNotes = "CanarySensitiveTaxNote44AB";
        String canaryPan = "CANRY9876K";

        try {
            Client vaultClient = clientRepository.save(new Client(
                    "CanaryVaultEntity Ltd", canaryPan, "18" + canaryPan + "1Z5",
                    canaryPhone, "canary@example.invalid", "guwahati"));

            // 1) Failed login attempt
            mockMvc.perform(post("/portal/login").with(csrf())
                    .with(req -> {
                        req.setRemoteAddr(canaryIpPortal);
                        return req;
                    })
                    .param("username", "partner.admin")
                    .param("password", "WrongSecretPass#999"))
                    .andExpect(status().is3xxRedirection());

            // 2) Valid login + MFA + recovery code regeneration
            MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", canaryIpPortal);
            User reloadedAdmin = userRepository.findById(adminUser.getId()).orElseThrow();
            String totpSecret = reloadedAdmin.getTotpSecret();
            String totpCode = totpMfaService.generateCurrentCode(totpSecret, Instant.now().getEpochSecond());

            MvcResult regenRes = mockMvc.perform(post("/api/portal/mfa/recovery-codes/regenerate")
                    .session(adminSession)
                    .with(csrf())
                    .with(req -> {
                        req.setRemoteAddr(canaryIpPortal);
                        return req;
                    })
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"code\":\"" + totpCode + "\"}"))
                    .andExpect(status().isOk())
                    .andReturn();

            List<String> recoveryCodes = new ArrayList<>();
            for (JsonNode n : objectMapper.readTree(regenRes.getResponse().getContentAsString()).path("recoveryCodes")) {
                recoveryCodes.add(n.asString());
            }

            // 3) Public booking + callback with canary PII and canary IP
            mockMvc.perform(post("/api/consultations/book")
                    .with(req -> {
                        req.setRemoteAddr(canaryIpBooking);
                        return req;
                    })
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(Map.of(
                            "clientName", canaryClientName,
                            "clientPhone", canaryPhone,
                            "practiceArea", "income_tax",
                            "office", "guwahati",
                            "mode", "in_person",
                            "notes", canaryNotes))))
                    .andExpect(status().isCreated());

            mockMvc.perform(post("/api/consultations/quick-callback")
                    .with(req -> {
                        req.setRemoteAddr(canaryIpBooking);
                        return req;
                    })
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(Map.of(
                            "name", canaryClientName,
                            "phone", canaryPhone,
                            "topic", "Audit Query",
                            "isPriority", true))))
                    .andExpect(status().isCreated());

            // 4) Outbox dispatch (logs ref info) & Vault upload
            mockMvc.perform(post("/api/portal/outbox/dispatch").session(adminSession).with(csrf()))
                    .andExpect(status().isOk());

            byte[] pdfBytes = ("%PDF-1.4\n%" + canaryPan + "\n").getBytes(StandardCharsets.US_ASCII);
            mockMvc.perform(multipart("/api/portal/vault/upload")
                    .file(new MockMultipartFile("file", "canary-upload.pdf", "application/pdf", pdfBytes))
                    .param("clientId", String.valueOf(vaultClient.getId()))
                    .session(adminSession)
                    .with(csrf()))
                    .andExpect(status().isCreated());

            StringBuilder allLogs = new StringBuilder();
            for (ILoggingEvent event : appender.list) {
                allLogs.append(event.getFormattedMessage()).append('\n');
                if (event.getThrowableProxy() != null) {
                    allLogs.append(ThrowableProxyUtil.asString(event.getThrowableProxy())).append('\n');
                }
            }
            String captured = allLogs.toString();

            assertThat(captured)
                    .doesNotContain("AdminPass#2026")
                    .doesNotContain("WrongSecretPass#999")
                    .doesNotContain(totpSecret)
                    .doesNotContain(canaryClientName)
                    .doesNotContain(canaryPhone)
                    .doesNotContain("98111 77665")
                    .doesNotContain(canaryNotes)
                    .doesNotContain(canaryPan)
                    .doesNotContain(canaryIpBooking)
                    .doesNotContain(canaryIpPortal);

            for (String code : recoveryCodes) {
                assertThat(captured).doesNotContain(code);
            }
        } finally {
            rootLogger.detachAppender(appender);
            appender.stop();
        }
    }

    private static String randomAesKeyBase64() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return Base64.getEncoder().encodeToString(bytes);
    }

    @Test
    void neonDatabaseUrlPostProcessorAndDemoPortfolioSeederWorkIdempotently() {
        org.springframework.mock.env.MockEnvironment env = new org.springframework.mock.env.MockEnvironment();
        env.setProperty(
                "DATABASE_URL",
                "postgresql://neondb_owner:s3cr%40tPass@ep-cool-sky-123456.ap-southeast-1.aws.neon.tech/neondb?sslmode=require");

        new DatabaseUrlEnvironmentPostProcessor().postProcessEnvironment(env, null);

        assertThat(env.getProperty("DB_URL"))
                .isEqualTo("jdbc:postgresql://ep-cool-sky-123456.ap-southeast-1.aws.neon.tech:5432/neondb?sslmode=require");
        assertThat(env.getProperty("DB_USERNAME")).isEqualTo("neondb_owner");
        assertThat(env.getProperty("DB_PASSWORD")).isEqualTo("s3cr@tPass");

        // Clear clients so DemoPortfolioSeeder runs against empty clients table, then verify second run is no-op
        outboxRepository.deleteAll();
        vaultDocumentRepository.deleteAll();
        udinRepository.deleteAll();
        engagementRepository.deleteAll();
        invoiceRepository.deleteAll();
        taskRepository.deleteAll();
        clientRepository.deleteAll();

        DemoPortfolioSeeder seeder = new DemoPortfolioSeeder(
                clientRepository,
                userRepository,
                taskRepository,
                engagementRepository,
                invoiceRepository,
                documentVaultService,
                auditService,
                passwordEncoder);
        seeder.run(new org.springframework.boot.DefaultApplicationArguments());

        long seededClients = clientRepository.count();
        long seededTasks = taskRepository.count();
        long seededInvoices = invoiceRepository.count();
        assertThat(seededClients).isEqualTo(4L);
        assertThat(seededTasks).isEqualTo(4L);
        assertThat(seededInvoices).isEqualTo(2L);
        assertThat(engagementRepository.count()).isEqualTo(2L);
        assertThat(vaultDocumentRepository.count()).isEqualTo(1L);

        // Second run must be a strict no-op when clients already exist
        seeder.run(new org.springframework.boot.DefaultApplicationArguments());
        assertThat(clientRepository.count()).isEqualTo(seededClients);
        assertThat(taskRepository.count()).isEqualTo(seededTasks);
        assertThat(invoiceRepository.count()).isEqualTo(seededInvoices);
    }
}
