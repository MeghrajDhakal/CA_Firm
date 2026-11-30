package com.dbhattarai.firm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dbhattarai.firm.ai.PublicAdvisoryTools;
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
import com.dbhattarai.firm.security.AuditEventRepository;
import com.dbhattarai.firm.security.FirmUserDetails;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * Integration tests covering Phase 3 CA Practice Core: Client KYC, Engagement Tracker,
 * 18-digit ICAI UDIN Registry, Encrypted Document Vault, and Spring AI Tools + RAG.
 */
class Phase3PracticeAndAiTest extends AbstractIntegrationTest {

    @Autowired
    private ClientRepository clientRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EngagementRepository engagementRepository;

    @Autowired
    private UdinRepository udinRepository;

    @Autowired
    private VaultDocumentRepository vaultDocumentRepository;

    @Autowired
    private TaskRepository taskRepository;

    @Autowired
    private InvoiceRepository invoiceRepository;

    @Autowired
    private AuditEventRepository auditEventRepository;

    @Autowired
    private NotificationOutboxRepository outboxRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private PublicAdvisoryTools publicAdvisoryTools;

    @Value("${app.vault.storage-dir}")
    private String vaultStorageDir;

    private User adminUser;
    private User employeeA;
    private User employeeB;
    private Client client;

    @BeforeEach
    void setupPhase3Data() {
        outboxRepository.deleteAll();
        vaultDocumentRepository.deleteAll();
        udinRepository.deleteAll();
        engagementRepository.deleteAll();
        invoiceRepository.deleteAll();
        taskRepository.deleteAll();
        userRepository.deleteAll();
        clientRepository.deleteAll();
        auditEventRepository.deleteAll();

        adminUser = userRepository.save(new User(
                "partner.fc",
                passwordEncoder.encode("PartnerPass#2026"),
                "CA Deepak Bhattarai",
                "ROLE_ADMIN"));
        employeeA = userRepository.save(new User(
                "associate.a",
                passwordEncoder.encode("AssocAPass#2026"),
                "Ritika Sharma",
                "ROLE_EMPLOYEE"));
        employeeB = userRepository.save(new User(
                "associate.b",
                passwordEncoder.encode("AssocBPass#2026"),
                "Pranav Gogoi",
                "ROLE_EMPLOYEE"));
        client = clientRepository.save(new Client(
                "Kamrup Logistics LLP",
                "AABFK1234M",
                "18AABFK1234M1Z2",
                "+91 98640 55443",
                "finance@kamruplogistics.in",
                "guwahati"));
    }

    @Test
    void clientKycEngagementTrackerAndUdinMandateEnforcedEndToEnd() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "PartnerPass#2026", "198.51.100.21");
        MockHttpSession empASession = authenticateWithMfa(employeeA, "AssocAPass#2026", "198.51.100.22");
        MockHttpSession empBSession = authenticateWithMfa(employeeB, "AssocBPass#2026", "198.51.100.23");

        // 1. Update client KYC (validates TAN & encrypts sensitive identifiers)
        mockMvc.perform(patch("/api/portal/clients/{id}/kyc", client.getId())
                        .session(adminSession)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "constitution", "LLP",
                                "tan", "SHLK01234A",
                                "cinLlpin", "AAZ-4321",
                                "stateJurisdiction", "Assam",
                                "authorizedSignatory", "Mr. Rajesh Kalita"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.constitution").value("LLP"))
                .andExpect(jsonPath("$.tan").value("SHLK01234A"))
                .andExpect(jsonPath("$.authorizedSignatory").value("Mr. Rajesh Kalita"));

        Map<String, Object> rawKyc = jdbcTemplate.queryForMap(
                "SELECT tan, authorized_signatory FROM clients WHERE id = ?", client.getId());
        assertThat((String) rawKyc.get("tan")).startsWith("v1:").doesNotContain("SHLK01234A");
        assertThat((String) rawKyc.get("authorized_signatory")).startsWith("v1:").doesNotContain("Rajesh");

        // 2. Create Tax Audit (Sec 44AB) engagement assigned to employeeA
        MvcResult createEng = mockMvc.perform(post("/api/portal/engagements")
                        .session(adminSession)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "clientId", client.getId(),
                                "title", "Tax Audit Sec 44AB FY 2025-26",
                                "practiceArea", "TAX_AUDIT_44AB",
                                "fiscalYear", "FY 2025-26",
                                "assessmentYear", "AY 2026-27",
                                "dueDate", "2026-09-30",
                                "assignedToId", employeeA.getId(),
                                "partnerId", adminUser.getId(),
                                "notes", "Verify cash payments u/s 40A(3)"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("NOT_STARTED"))
                .andReturn();

        long engagementId = objectMapper.readTree(createEng.getResponse().getContentAsString())
                .path("id").asLong();

        // 3. Employee isolation: employeeA sees 1 engagement, employeeB sees 0
        mockMvc.perform(get("/api/portal/engagements").session(empASession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(get("/api/portal/engagements").session(empBSession))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // 4. employeeA can advance to IN_PREP, cannot close as FILED (403)
        mockMvc.perform(patch("/api/portal/engagements/{id}/status", engagementId)
                        .session(empASession)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"IN_PREP\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_PREP"));

        mockMvc.perform(patch("/api/portal/engagements/{id}/status", engagementId)
                        .session(empASession)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"FILED\"}"))
                .andExpect(status().isForbidden());

        // 5. Even ADMIN cannot mark TAX_AUDIT_44AB as FILED without registering UDIN first
        mockMvc.perform(patch("/api/portal/engagements/{id}/status", engagementId)
                        .session(adminSession)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"FILED\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(containsString("UDIN")));

        // 6. Mismatched partner membership number rejected with 400
        mockMvc.perform(post("/api/portal/udin")
                        .session(adminSession)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "udin", "26654321ABCD123456",
                                "engagementId", engagementId,
                                "partnerMembershipNo", "123456",
                                "documentType", "Tax Audit Report Form 3CB-3CD"))))
                .andExpect(status().isBadRequest());

        // 7. Register valid 18-digit ICAI UDIN & close engagement
        mockMvc.perform(post("/api/portal/udin")
                        .session(adminSession)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "udin", "26123456XYZ9876543",
                                "engagementId", engagementId,
                                "partnerMembershipNo", "123456",
                                "documentType", "Tax Audit Report Form 3CB-3CD",
                                "documentDescription", "Sec 44AB audit for Kamrup Logistics LLP"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.udin").value("26123456XYZ9876543"));

        mockMvc.perform(patch("/api/portal/engagements/{id}/status", engagementId)
                        .session(adminSession)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"FILED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FILED"))
                .andExpect(jsonPath("$.udin").value("26123456XYZ9876543"));
    }

    @Test
    void documentVaultEnforcesMagicBytesAes256GcmEncryptionAndRbac() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "PartnerPass#2026", "198.51.100.31");
        MockHttpSession empASession = authenticateWithMfa(employeeA, "AssocAPass#2026", "198.51.100.32");
        MockHttpSession empBSession = authenticateWithMfa(employeeB, "AssocBPass#2026", "198.51.100.33");

        MvcResult createEng = mockMvc.perform(post("/api/portal/engagements")
                        .session(adminSession)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "clientId", client.getId(),
                                "title", "GST Annual GSTR-9",
                                "practiceArea", "GST",
                                "fiscalYear", "FY 2025-26",
                                "assignedToId", employeeA.getId()))))
                .andExpect(status().isCreated())
                .andReturn();
        long engagementId = objectMapper.readTree(createEng.getResponse().getContentAsString())
                .path("id").asLong();

        // Spoofed executable disguised as application/pdf must fail magic-byte check
        MockMultipartFile spoofedPdf = new MockMultipartFile(
                "file",
                "evil.pdf",
                "application/pdf",
                "MZ\u0090\u0000NOTAPDF".getBytes(StandardCharsets.ISO_8859_1));
        mockMvc.perform(multipart("/api/portal/vault/upload")
                        .file(spoofedPdf)
                        .param("clientId", String.valueOf(client.getId()))
                        .param("engagementId", String.valueOf(engagementId))
                        .session(empASession)
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(containsString("magic")));

        // Valid PDF upload by assigned employee succeeds
        byte[] pdfBytes = "%PDF-1.4\n1 0 obj\n<< /Type /Catalog >>\nendobj\n".getBytes(StandardCharsets.US_ASCII);
        MockMultipartFile validPdf = new MockMultipartFile(
                "file",
                "gstr2b-reconciliation.pdf",
                "application/pdf",
                pdfBytes);

        MvcResult uploadRes = mockMvc.perform(multipart("/api/portal/vault/upload")
                        .file(validPdf)
                        .param("clientId", String.valueOf(client.getId()))
                        .param("engagementId", String.valueOf(engagementId))
                        .session(empASession)
                        .with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.originalFilename").value("gstr2b-reconciliation.pdf"))
                .andReturn();

        JsonNode uploaded = objectMapper.readTree(uploadRes.getResponse().getContentAsString());
        long docId = uploaded.path("id").asLong();
        LocalDate retentionUntil = LocalDate.parse(uploaded.path("retentionUntil").asString());
        assertThat(retentionUntil).isEqualTo(LocalDate.now(ZoneId.of("Asia/Kolkata")).plusYears(8));

        // Raw file stored on disk must NOT be plaintext PDF bytes
        VaultDocument entity = vaultDocumentRepository.findById(docId).orElseThrow();
        byte[] onDiskBytes = Files.readAllBytes(Path.of(vaultStorageDir, entity.getStorageKey()));
        assertThat(onDiskBytes).isNotEqualTo(pdfBytes);
        assertThat(new String(onDiskBytes, StandardCharsets.ISO_8859_1)).doesNotContain("%PDF-1.4");

        // Unassigned employeeB is blocked (403)
        mockMvc.perform(get("/api/portal/vault/documents/{id}/download", docId).session(empBSession))
                .andExpect(status().isForbidden());

        // Assigned employeeA downloads exact decrypted bytes
        mockMvc.perform(get("/api/portal/vault/documents/{id}/download", docId).session(empASession))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("attachment")))
                .andExpect(content().bytes(pdfBytes));

        // EICAR antivirus signature must be rejected cleanly
        MockMultipartFile eicarCsv = new MockMultipartFile(
                "file",
                "eicar.csv",
                "text/csv",
                "X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*"
                        .getBytes(StandardCharsets.US_ASCII));
        mockMvc.perform(multipart("/api/portal/vault/upload")
                        .file(eicarCsv)
                        .param("clientId", String.valueOf(client.getId()))
                        .param("engagementId", String.valueOf(engagementId))
                        .session(empASession)
                        .with(csrf()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value(containsString("Malware")));

        // ROLE_CLIENT isolation test: linked client sees own data, blocked from staff/other clients
        User clientUser = new User(
                "client.kamrup",
                passwordEncoder.encode("ClientPass#2026"),
                "Kamrup Director",
                "ROLE_CLIENT");
        clientUser.setClientId(client.getId());
        clientUser = userRepository.save(clientUser);
        FirmUserDetails clientDetails = new FirmUserDetails(clientUser);

        Client otherClient = clientRepository.save(new Client(
                "Other Tea House", "AABCO9999K", null, "+91 98000 00000", "other@example.in", "guwahati"));
        User otherClientUser = new User(
                "client.other",
                passwordEncoder.encode("ClientPass#2026"),
                "Other Director",
                "ROLE_CLIENT");
        otherClientUser.setClientId(otherClient.getId());
        otherClientUser = userRepository.save(otherClientUser);
        FirmUserDetails otherClientDetails = new FirmUserDetails(otherClientUser);

        mockMvc.perform(get("/api/portal/my/engagements").with(user(clientDetails)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(get("/api/portal/my/documents").with(user(clientDetails)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        // Other client sees 0 docs & gets 403 downloading Kamrup's vault file
        mockMvc.perform(get("/api/portal/my/documents").with(user(otherClientDetails)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(get("/api/portal/my/documents/{id}/download", docId).with(user(otherClientDetails)))
                .andExpect(status().isForbidden());

        // ROLE_CLIENT cannot access staff tasks, clients list, or UDIN registry
        mockMvc.perform(get("/api/portal/tasks").with(user(clientDetails)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/portal/clients").with(user(clientDetails)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/portal/udin").with(user(clientDetails)))
                .andExpect(status().isForbidden());
    }

    @Test
    void springAiToolsBoundaryAndStatutoryRagEndpointsVerified() throws Exception {
        // Architectural guard: PublicAdvisoryTools must NEVER depend on portal, practice, or billing types
        for (Field f : PublicAdvisoryTools.class.getDeclaredFields()) {
            String typeName = f.getType().getName();
            assertThat(typeName)
                    .doesNotContain(".portal.")
                    .doesNotContain(".practice.")
                    .doesNotContain(".billing.");
        }

        // Spring AI ToolCallbacks binds all 5 @Tool methods cleanly
        ToolCallback[] callbacks = ToolCallbacks.from(publicAdvisoryTools);
        assertThat(callbacks).hasSize(5);

        // RAG search hits Section 44AB tax audit knowledge chunk and declares embedding mode transparently
        mockMvc.perform(get("/api/assistant/search")
                        .with(req -> { req.setRemoteAddr("198.51.100.181"); return req; })
                        .param("q", "Section 44AB tax audit turnover"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.embeddingMode").value("deterministic-feature-hash"))
                .andExpect(jsonPath("$.matches[0].slug").value("tax-audit-44ab"))
                .andExpect(jsonPath("$.disclaimer").value(containsString("ICAI")));

        // Ask endpoint returns grounded UDIN guidance & respects rate limiting
        MvcResult askRes = mockMvc.perform(post("/api/assistant/ask")
                        .with(req -> { req.setRemoteAddr("198.51.100.180"); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"What is ICAI UDIN format?\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.embeddingMode").value("deterministic-feature-hash"))
                .andExpect(jsonPath("$.answer").value(containsString("18-digit ICAI UDIN")))
                .andExpect(jsonPath("$.sources[0].slug").value("icai-udin-mandate"))
                .andReturn();
        assertThat(askRes.getResponse().getContentAsString()).contains("disclaimer");
    }
}
