package com.dbhattarai.firm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dbhattarai.firm.billing.InvoiceRepository;
import com.dbhattarai.firm.portal.Client;
import com.dbhattarai.firm.portal.ClientRepository;
import com.dbhattarai.firm.portal.TaskRepository;
import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import com.dbhattarai.firm.practice.EngagementRepository;
import com.dbhattarai.firm.practice.NotificationOutboxRepository;
import com.dbhattarai.firm.practice.UdinRepository;
import com.dbhattarai.firm.practice.VaultDocument;
import com.dbhattarai.firm.practice.VaultDocumentRepository;
import com.dbhattarai.firm.publicsite.repository.ConsultationRepository;
import com.dbhattarai.firm.publicsite.repository.QuickCallbackRepository;
import com.dbhattarai.firm.security.AuditEventRepository;
import com.dbhattarai.firm.security.MfaRecoveryCodeRepository;
import com.dbhattarai.firm.security.PiiCryptoService;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Focused integration tests for field/blob encryption hardening (4a-4c),
 * portal dashboard/template role rendering, static assets, and Edge proxy configs.
 */
class SecurityHardeningAndPortalUiAssetsTest extends AbstractIntegrationTest {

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
    @Autowired private PasswordEncoder passwordEncoder;

    @Value("${app.vault.storage-dir}")
    private String vaultStorageDir;

    private User adminUser;
    private User employeeUser;
    private Client client;

    @BeforeEach
    void setupSecurityFixture() {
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
            "Brahmaputra Tea Estates Pvt Ltd", "AABCB1234F", "18AABCB1234F1Z5",
            "+91 98640 11223", "accounts@brahmaputratea.in", "guwahati"));
    }

    @Test
    void versionPrefixedInputsAlwaysEncryptedAndRoundTripWithoutError() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.141");

        mockMvc.perform(post("/api/consultations/book")
                .with(req -> { req.setRemoteAddr("198.51.100.142"); return req; })
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "clientName", "v1:NotBase64Prefix!!!",
                    "clientPhone", "+91 98765 43210",
                    "practiceArea", "gst",
                    "office", "guwahati",
                    "mode", "in_person",
                    "notes", "v1:FakeHeaderPayload"))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.booking.clientName").value("v1:NotBase64Prefix!!!"))
            .andExpect(jsonPath("$.booking.notes").value("v1:FakeHeaderPayload"));

        Map<String, Object> rawRow = jdbcTemplate.queryForMap("SELECT client_name, notes FROM consultations LIMIT 1");
        assertThat((String) rawRow.get("client_name")).startsWith("v1:").isNotEqualTo("v1:NotBase64Prefix!!!");
        assertThat((String) rawRow.get("notes")).startsWith("v1:").isNotEqualTo("v1:FakeHeaderPayload");

        mockMvc.perform(get("/api/consultations/inquiries").session(adminSession))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.recentConsultations[0].clientName").value("v1:NotBase64Prefix!!!"))
            .andExpect(jsonPath("$.recentConsultations[0].notes").value("v1:FakeHeaderPayload"));
    }

    @Test
    void vaultBlobsVersionTaggedAndReadableAcrossKeyRotation() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.143");

        byte[] pdfBytes = "%PDF-1.4\n1 0 obj\n<< /Type /Catalog >>\nendobj\n".getBytes(StandardCharsets.US_ASCII);
        MockMultipartFile validPdf = new MockMultipartFile("file", "vault-versioned.pdf", "application/pdf", pdfBytes);
        MvcResult uploadRes = mockMvc.perform(multipart("/api/portal/vault/upload")
                .file(validPdf)
                .param("clientId", String.valueOf(client.getId()))
                .session(adminSession).with(csrf()))
            .andExpect(status().isCreated()).andReturn();
        long docId = objectMapper.readTree(uploadRes.getResponse().getContentAsString()).path("id").asLong();
        VaultDocument doc = vaultDocumentRepository.findById(docId).orElseThrow();
        byte[] onDisk = Files.readAllBytes(Path.of(vaultStorageDir, doc.getStorageKey()));
        assertThat(new String(onDisk, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("DBENC");
        assertThat(onDisk[5]).isEqualTo((byte) 0);

        byte[] k1Raw = new byte[32];
        byte[] k2Raw = new byte[32];
        new SecureRandom().nextBytes(k1Raw);
        new SecureRandom().nextBytes(k2Raw);
        String k1 = Base64.getEncoder().encodeToString(k1Raw);
        String k2 = Base64.getEncoder().encodeToString(k2Raw);
        PiiCryptoService v1Crypto = new PiiCryptoService(k1, "v1:" + k1, "v1", "pepper-vault", false);
        PiiCryptoService v2Crypto = new PiiCryptoService(k2, "v1:" + k1 + ",v2:" + k2, "v2", "pepper-vault", false);

        assertThat(v2Crypto.decryptVersionedBlob(v1Crypto.encryptVersionedBlob(pdfBytes))).isEqualTo(pdfBytes);
        assertThat(v2Crypto.decryptVersionedBlob(v1Crypto.encryptBytes(pdfBytes))).isEqualTo(pdfBytes);
        assertThat(v2Crypto.decryptVersionedBlob(v2Crypto.encryptVersionedBlob(pdfBytes))).isEqualTo(pdfBytes);
    }

    @Test
    void enrolledMfaCannotBeOverwrittenWithoutCurrentValidCode() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.144");
        adminUser = userRepository.findById(adminUser.getId()).orElseThrow();
        String originalSecret = adminUser.getTotpSecret();
        assertThat(originalSecret).isNotBlank();

        mockMvc.perform(post("/api/portal/mfa/enroll")
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/portal/mfa/enroll")
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentCode\":\"000000\"}"))
            .andExpect(status().isForbidden());

        User adminAfterBlocked = userRepository.findById(adminUser.getId()).orElseThrow();
        assertThat(adminAfterBlocked.isMfaEnabled()).isTrue();
        assertThat(adminAfterBlocked.getTotpSecret()).isEqualTo(originalSecret);

        String validAdminCode = totpMfaService.generateCurrentCode(originalSecret, Instant.now().getEpochSecond());
        MvcResult reEnrollRes = mockMvc.perform(post("/api/portal/mfa/enroll")
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentCode\":\"" + validAdminCode + "\"}"))
            .andExpect(status().isOk()).andReturn();
        var reEnrollJson = objectMapper.readTree(reEnrollRes.getResponse().getContentAsString());
        String rotatedSecret = reEnrollJson.path("secret").asString();
        assertThat(reEnrollJson.path("qrCodeDataUri").asString()).startsWith("data:image/svg+xml;base64,");
        String confirmCode = totpMfaService.generateCurrentCode(rotatedSecret, Instant.now().getEpochSecond());

        mockMvc.perform(post("/api/portal/mfa/confirm")
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + confirmCode + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.mfaEnabled").value(true))
            .andExpect(jsonPath("$.recoveryCodes.length()").value(10));
    }

    @Test
    void portalAssetsUiControlsAndNginxHardeningVerified() throws Exception {
        byte[] expectedCss = Files.readAllBytes(Path.of("src/main/resources/static/css/portal.css"));
        mockMvc.perform(get("/css/portal.css"))
            .andExpect(status().isOk())
            .andExpect(content().bytes(expectedCss));

        String portalJs = Files.readString(Path.of("src/main/resources/static/js/portal.js"), StandardCharsets.UTF_8);
        assertThat(portalJs).doesNotContain("innerHTML").contains("Never signed in");

        mockMvc.perform(get("/portal/login?expired"))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("temporary password has expired")));

        mockMvc.perform(get("/portal/login?mfaExpired"))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("enrollment window has expired")));

        mockMvc.perform(get("/portal/login?revoked"))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("session was ended")));

        MockHttpSession empSession = authenticateWithMfa(employeeUser, "StaffPass#2026", "198.51.100.145");
        mockMvc.perform(get("/portal").session(empSession))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("employeeTaskWorkspace")))
            .andExpect(content().string(containsString("regenRecoveryForm")))
            .andExpect(content().string(not(containsString("resetMfaDialog"))))
            .andExpect(content().string(not(containsString("adminTeamCard"))));

        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.146");
        mockMvc.perform(get("/portal").session(adminSession))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("adminTeamCard")))
            .andExpect(content().string(containsString("resetMfaDialog")))
            .andExpect(content().string(containsString("regenRecoveryForm")))
            .andExpect(content().string(not(containsString("employeeTaskWorkspace"))));

        String nginxConf = Files.readString(Path.of("deploy/nginx.conf"), StandardCharsets.UTF_8);
        assertThat(nginxConf)
            .contains("map $request_method $portal_auth_limit_key")
            .contains("limit_req_zone")
            .contains("location = /portal/login")
            .contains("location = /portal/mfa")
            .contains("real_ip_header CF-Connecting-IP");
    }

    @Test
    void mfaEnrollmentRendersOfflineSvgQrCodeCopyButtonAndCspNonce() throws Exception {
        // 1. Un-enrolled staff user logs in -> GET /portal/mfa shows QR code, copy button, and CSP-nonced script
        MvcResult unEnrolledLogin = mockMvc.perform(post("/portal/login")
                .with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.147"); return req; })
                .param("username", employeeUser.getUsername())
                .param("password", "StaffPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"))
            .andReturn();
        MockHttpSession unEnrolledSession = (MockHttpSession) unEnrolledLogin.getRequest().getSession(false);
        assertThat(unEnrolledSession).isNotNull();

        MvcResult mfaEnrollPage = mockMvc.perform(get("/portal/mfa").session(unEnrolledSession))
            .andExpect(status().isOk())
            .andReturn();

        String cspHeader = mfaEnrollPage.getResponse().getHeader("Content-Security-Policy");
        assertThat(cspHeader)
            .isNotBlank()
            .contains("img-src 'self' data:");
        Matcher nonceMatcher = Pattern.compile("script-src 'self' 'nonce-([^']+)'").matcher(cspHeader);
        assertThat(nonceMatcher.find()).as("CSP header must include script-src nonce").isTrue();
        String headerNonce = nonceMatcher.group(1);

        String html = mfaEnrollPage.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(html)
            .contains("/css/portal.css")
            .contains("id=\"mfaQrCodeImage\"")
            .contains("data:image/svg+xml;base64,")
            .contains("id=\"copyMfaSecretBtn\"")
            .contains("id=\"copyMfaSecretStatus\"")
            .contains("id=\"mfaEnrollmentSecret\"")
            .contains("id=\"mfaOtpAuthUri\"")
            .contains("<script nonce=\"" + headerNonce + "\">")
            .doesNotContain("onclick=")
            .doesNotContain("innerHTML");

        Matcher qrSrcMatcher = Pattern.compile(
                "id=\"mfaQrCodeImage\"[^>]*src=\"(data:image/svg\\+xml;base64,[^\"]+)\"")
            .matcher(html);
        assertThat(qrSrcMatcher.find()).as("mfaQrCodeImage must carry data:image/svg+xml;base64 src").isTrue();
        assertValidQrSvgDataUri(qrSrcMatcher.group(1));

        // 2. POST /api/portal/mfa/enroll (initial enrollment) includes qrCodeDataUri
        MvcResult enrollApiRes = mockMvc.perform(post("/api/portal/mfa/enroll")
                .session(unEnrolledSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.secret").isNotEmpty())
            .andExpect(jsonPath("$.otpauthUri").isNotEmpty())
            .andReturn();

        String apiQrDataUri = objectMapper.readTree(enrollApiRes.getResponse().getContentAsString())
            .path("qrCodeDataUri").asString();
        assertValidQrSvgDataUri(apiQrDataUri);

        // 3. Already MFA-enrolled user -> GET /portal/mfa omits QR image and enrollment secret
        adminUser.setTotpSecret(totpMfaService.generateSecret());
        adminUser.setMfaEnabled(true);
        userRepository.save(adminUser);

        MvcResult enrolledLogin = mockMvc.perform(post("/portal/login")
                .with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.148"); return req; })
                .param("username", adminUser.getUsername())
                .param("password", "AdminPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"))
            .andReturn();
        MockHttpSession enrolledSession = (MockHttpSession) enrolledLogin.getRequest().getSession(false);
        assertThat(enrolledSession).isNotNull();

        mockMvc.perform(get("/portal/mfa").session(enrolledSession))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("id=\"portalMfaForm\"")))
            .andExpect(content().string(containsString("id=\"totpCode\"")))
            .andExpect(content().string(not(containsString("mfaQrCodeImage"))))
            .andExpect(content().string(not(containsString("mfaEnrollmentSecret"))))
            .andExpect(content().string(not(containsString("copyMfaSecretBtn"))))
            .andExpect(content().string(not(containsString("data:image/svg+xml;base64,"))));
    }

    private static void assertValidQrSvgDataUri(String dataUri) {
        String prefix = "data:image/svg+xml;base64,";
        assertThat(dataUri).startsWith(prefix);
        byte[] decoded = Base64.getDecoder().decode(dataUri.substring(prefix.length()));
        String svg = new String(decoded, StandardCharsets.UTF_8);
        assertThat(svg)
            .startsWith("<svg")
            .contains("xmlns=\"http://www.w3.org/2000/svg\"")
            .contains("<rect")
            .contains("fill=\"#ffffff\"")
            .contains("<path")
            .contains("fill=\"#000000\"")
            .endsWith("</svg>");
    }
}
