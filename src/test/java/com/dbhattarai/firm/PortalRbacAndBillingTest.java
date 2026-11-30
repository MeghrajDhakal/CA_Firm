package com.dbhattarai.firm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dbhattarai.firm.billing.Invoice;
import com.dbhattarai.firm.billing.InvoiceRepository;
import com.dbhattarai.firm.portal.BillingStatus;
import com.dbhattarai.firm.portal.Client;
import com.dbhattarai.firm.portal.ClientRepository;
import com.dbhattarai.firm.portal.Task;
import com.dbhattarai.firm.portal.TaskRepository;
import com.dbhattarai.firm.portal.TaskStatus;
import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import com.dbhattarai.firm.practice.EngagementRepository;
import com.dbhattarai.firm.practice.NotificationOutboxRepository;
import com.dbhattarai.firm.practice.UdinRepository;
import com.dbhattarai.firm.practice.VaultDocumentRepository;
import com.dbhattarai.firm.publicsite.entity.Consultation;
import com.dbhattarai.firm.publicsite.repository.ConsultationRepository;
import com.dbhattarai.firm.publicsite.repository.QuickCallbackRepository;
import com.dbhattarai.firm.security.AdminBootstrapRunner;
import com.dbhattarai.firm.security.AuditEventRepository;
import com.dbhattarai.firm.security.AuditService;
import com.dbhattarai.firm.security.FirmUserDetails;
import com.dbhattarai.firm.security.PiiCryptoService;
import com.dbhattarai.firm.security.PublicPostRateLimitFilter;
import com.dbhattarai.firm.security.RateLimitService;
import com.dbhattarai.firm.security.TotpMfaService;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.FormulaEvaluator;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * Integration tests covering Spring Security hardening, CORS, RBAC, DTO field isolation,
 * BigDecimal billing precision, and Apache POI XLSX / Apache Commons CSV exports.
 */
class PortalRbacAndBillingTest extends AbstractIntegrationTest {

    @Autowired
    private InvoiceRepository invoiceRepository;

    @Autowired
    private TaskRepository taskRepository;

    @Autowired
    private ClientRepository clientRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private ConsultationRepository consultationRepository;

    @Autowired
    private QuickCallbackRepository quickCallbackRepository;

    @Autowired
    private VaultDocumentRepository vaultDocumentRepository;

    @Autowired
    private UdinRepository udinRepository;

    @Autowired
    private EngagementRepository engagementRepository;

    @Autowired
    private AuditEventRepository auditEventRepository;

    @Autowired
    private NotificationOutboxRepository outboxRepository;

    @Autowired
    private AuditService auditService;

    @Autowired
    private TotpMfaService totpMfaService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private User adminUser;
    private User employeeA;
    private User employeeB;
    private Client primaryClient;
    private Task employeeATask;
    private Task employeeBTask;

    @BeforeEach
    void seedPortalData() {
        outboxRepository.deleteAll();
        vaultDocumentRepository.deleteAll();
        udinRepository.deleteAll();
        engagementRepository.deleteAll();
        invoiceRepository.deleteAll();
        taskRepository.deleteAll();
        userRepository.deleteAll();
        clientRepository.deleteAll();
        consultationRepository.deleteAll();
        quickCallbackRepository.deleteAll();
        auditEventRepository.deleteAll();

        adminUser = userRepository.save(new User(
            "partner.admin",
            passwordEncoder.encode("AdminPass#2026"),
            "CA Deepak Bhattarai",
            "ROLE_ADMIN"
        ));
        employeeA = userRepository.save(new User(
            "associate.one",
            passwordEncoder.encode("StaffPass#2026"),
            "Ananya Das",
            "ROLE_EMPLOYEE"
        ));
        employeeB = userRepository.save(new User(
            "associate.two",
            passwordEncoder.encode("StaffPass#2026"),
            "Bikash Bora",
            "ROLE_EMPLOYEE"
        ));

        primaryClient = clientRepository.save(new Client(
            "Brahmaputra Tea Estates Pvt Ltd",
            "AABCB1234F",
            "18AABCB1234F1Z5",
            "+91 98640 11223",
            "accounts@brahmaputratea.in",
            "guwahati"
        ));

        Task t1 = new Task();
        t1.setTitle("Q3 GSTR-3B Reconciliation");
        t1.setDescription("Reconcile GSTR-2B ITC register for Assam plant");
        t1.setStatus(TaskStatus.IN_PROGRESS);
        t1.setDeadline(LocalDate.of(2026, 11, 20));
        t1.setClient(primaryClient);
        t1.setAssignedTo(employeeA);
        t1.setAmount(new BigDecimal("12345.67"));
        t1.setBillingStatus(BillingStatus.UNBILLED);
        employeeATask = taskRepository.save(t1);

        Task t2 = new Task();
        t2.setTitle("Annual Tax Audit Sec 44AB");
        t2.setDescription("Form 3CD schedule verification");
        t2.setStatus(TaskStatus.PENDING);
        t2.setDeadline(LocalDate.of(2026, 12, 10));
        t2.setClient(primaryClient);
        t2.setAssignedTo(employeeB);
        t2.setAmount(new BigDecimal("45000.00"));
        t2.setBillingStatus(BillingStatus.UNBILLED);
        employeeBTask = taskRepository.save(t2);
    }

    @Test
    void securityHeadersPresentAndWildcardCorsRejected() throws Exception {
        mockMvc.perform(get("/health"))
            .andExpect(status().isOk())
            .andExpect(header().string("X-Content-Type-Options", "nosniff"))
            .andExpect(header().string("X-Frame-Options", "SAMEORIGIN"))
            .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"))
            .andExpect(header().string("Permissions-Policy", "camera=(), microphone=(), geolocation=()"))
            .andExpect(header().string("Cross-Origin-Opener-Policy", "same-origin-allow-popups"))
            .andExpect(header().exists("Content-Security-Policy"))
            .andExpect(header().exists("Strict-Transport-Security"));

        // Evil origin must never receive wildcard * or echoed evil origin
        MvcResult evilCors = mockMvc.perform(get("/api/offices")
                .header(HttpHeaders.ORIGIN, "https://evil-attacker.example"))
            .andReturn();
        String allowOrigin = evilCors.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
        assertThat(allowOrigin).isNotEqualTo("*");
        assertThat(allowOrigin).isNotEqualTo("https://evil-attacker.example");

        MvcResult evilPreflight = mockMvc.perform(options("/api/portal/tasks")
                .header(HttpHeaders.ORIGIN, "https://evil-attacker.example")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
            .andReturn();
        String preflightOrigin = evilPreflight.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
        assertThat(preflightOrigin).isNotEqualTo("*");
        assertThat(preflightOrigin).isNotEqualTo("https://evil-attacker.example");

        // Allowed origin succeeds without wildcard
        mockMvc.perform(get("/api/offices")
                .header(HttpHeaders.ORIGIN, "http://localhost:3000"))
            .andExpect(status().isOk())
            .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:3000"));
    }

    @Test
    void unauthenticatedRequestsToProtectedEndpointsAreRejected() throws Exception {
        mockMvc.perform(get("/api/consultations/inquiries"))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false));

        mockMvc.perform(get("/api/portal/tasks"))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false));

        mockMvc.perform(get("/api/billing/invoices"))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false));

        mockMvc.perform(get("/portal"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/login"));
    }

    @Test
    void formLoginAndPortalDashboardRespectRoleVisibility() throws Exception {
        // Un-enrolled staff must complete mandatory TOTP enrollment before entering /portal
        MvcResult empLogin = mockMvc.perform(post("/portal/login")
                .with(csrf())
                .with(req -> {
                    req.setRemoteAddr("198.51.100.1");
                    return req;
                })
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"))
            .andReturn();

        MockHttpSession empSession = (MockHttpSession) empLogin.getRequest().getSession(false);
        assertThat(empSession).isNotNull();

        mockMvc.perform(get("/portal/mfa").session(empSession))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("mfaEnrollmentSecret")));

        User enrolledEmp = userRepository.findByUsernameIgnoreCase("associate.one").orElseThrow();
        String empCode = totpMfaService.generateCurrentCode(enrolledEmp.getTotpSecret(), Instant.now().getEpochSecond());
        mockMvc.perform(post("/portal/mfa")
                .session(empSession)
                .with(csrf())
                .with(req -> {
                    req.setRemoteAddr("198.51.100.1");
                    return req;
                })
                .param("code", empCode))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa/recovery"));

        mockMvc.perform(get("/portal/mfa/recovery").session(empSession))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("mfaRecoveryCodesList")));

        mockMvc.perform(get("/portal").session(empSession))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("associate.one")))
            .andExpect(content().string(containsString("employeeOpenPoolCard")))
            .andExpect(content().string(not(containsString("portalAdminSection"))))
            .andExpect(content().string(not(containsString("/api/billing/invoices"))));

        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.2");

        mockMvc.perform(get("/portal").session(adminSession))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("partner.admin")))
            .andExpect(content().string(containsString("portalAdminSection")))
            .andExpect(content().string(containsString("adminAllTasksCard")))
            .andExpect(content().string(containsString("adminTeamCard")))
            .andExpect(content().string(containsString("/api/billing/invoices")));
    }

    @Test
    void employeeRoleEnforces403AndStrictFieldIsolation() throws Exception {
        MockHttpSession empSession = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.3");

        // Forbidden endpoints for ROLE_EMPLOYEE
        mockMvc.perform(get("/api/billing/invoices").session(empSession))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.success").value(false));

        mockMvc.perform(post("/api/billing/invoices")
                .session(empSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientId\":" + primaryClient.getId() + ",\"subtotal\":1000.00}"))
            .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/billing/invoices/export-csv").session(empSession))
            .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/consultations/inquiries").session(empSession))
            .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/portal/clients").session(empSession))
            .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/portal/audit-events").session(empSession))
            .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/portal/tasks")
                .session(empSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "title", "Unauthorized Task",
                    "clientId", primaryClient.getId(),
                    "assignedToId", employeeA.getId(),
                    "amount", 500
                ))))
            .andExpect(status().isForbidden());

        // Cross-employee task read & status patch must return 403
        mockMvc.perform(get("/api/portal/tasks/{id}", employeeBTask.getId()).session(empSession))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.success").value(false));

        mockMvc.perform(patch("/api/portal/tasks/{id}/status", employeeBTask.getId())
                .session(empSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"COMPLETED\"}"))
            .andExpect(status().isForbidden());

        // GET /api/portal/tasks returns ONLY employeeA's tasks and omits financial fields
        MvcResult listResult = mockMvc.perform(get("/api/portal/tasks").session(empSession))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode tasksArray = objectMapper.readTree(listResult.getResponse().getContentAsString());
        assertThat(tasksArray.isArray()).isTrue();
        assertThat(tasksArray).hasSize(1);

        JsonNode taskNode = tasksArray.get(0);
        assertThat(taskNode.path("id").asLong()).isEqualTo(employeeATask.getId());
        assertThat(taskNode.path("title").asString()).isEqualTo("Q3 GSTR-3B Reconciliation");
        assertThat(taskNode.path("clientName").asString()).isEqualTo("Brahmaputra Tea Estates Pvt Ltd");
        assertThat(taskNode.has("amount")).isFalse();
        assertThat(taskNode.has("billingStatus")).isFalse();
        assertThat(taskNode.has("invoiceNumber")).isFalse();
        assertThat(taskNode.has("clientId")).isFalse();
        assertThat(taskNode.has("assignedToId")).isFalse();

        // Missing CSRF token on session API mutation must be rejected with 403
        mockMvc.perform(patch("/api/portal/tasks/{id}/status", employeeATask.getId())
                .session(empSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"UNDER_REVIEW\"}"))
            .andExpect(status().isForbidden());

        // Own task PATCH status with CSRF succeeds and continues to omit financial fields
        MvcResult patchResult = mockMvc.perform(patch("/api/portal/tasks/{id}/status", employeeATask.getId())
                .session(empSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"UNDER_REVIEW\"}"))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode patchedNode = objectMapper.readTree(patchResult.getResponse().getContentAsString());
        assertThat(patchedNode.path("status").asString()).isEqualTo("UNDER_REVIEW");
        assertThat(patchedNode.has("amount")).isFalse();
        assertThat(patchedNode.has("billingStatus")).isFalse();
        assertThat(patchedNode.has("invoiceNumber")).isFalse();
    }

    @Test
    void withMockUserWithoutMfaIsBlockedAndVerifiedEmployeeSessionEnforcesDtoIsolationAndBilling403() throws Exception {
        mockMvc.perform(get("/api/portal/tasks").with(user("associate.one").roles("EMPLOYEE")))
            .andExpect(status().isForbidden());

        MockHttpSession empSession = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.4");
        MvcResult res = mockMvc.perform(get("/api/portal/tasks").session(empSession))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode arr = objectMapper.readTree(res.getResponse().getContentAsString());
        assertThat(arr).hasSize(1);
        assertThat(arr.get(0).has("amount")).isFalse();
        assertThat(arr.get(0).has("billingStatus")).isFalse();
        assertThat(arr.get(0).has("invoiceNumber")).isFalse();

        mockMvc.perform(get("/api/billing/invoices").session(empSession))
            .andExpect(status().isForbidden());
    }

    @Test
    void adminRoleSeesAdminTaskDtoCreatesTasksAndViewsInquiries() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.5");

        Consultation c = new Consultation();
        c.setBookingId("DBC-2026-8888");
        c.setClientName("Restricted Inquiry Client");
        c.setClientPhone("+91 99999 00000");
        c.setPracticeArea("gst");
        c.setOffice("guwahati");
        c.setMode("in_person");
        c.setWhatsappUrl("https://wa.me/918798478199?text=test");
        consultationRepository.save(c);

        MvcResult tasksRes = mockMvc.perform(get("/api/portal/tasks").session(adminSession))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode tasksArr = objectMapper.readTree(tasksRes.getResponse().getContentAsString());
        assertThat(tasksArr).hasSize(2);
        for (JsonNode node : tasksArr) {
            assertThat(node.hasNonNull("amount")).isTrue();
            assertThat(node.hasNonNull("billingStatus")).isTrue();
            assertThat(node.has("invoiceNumber")).isTrue();
        }

        // Negative amount is rejected with 400
        mockMvc.perform(post("/api/portal/tasks")
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "title", "Invalid Fee Task",
                    "clientId", primaryClient.getId(),
                    "assignedToId", employeeA.getId(),
                    "amount", new BigDecimal("-10.00")
                ))))
            .andExpect(status().isBadRequest());

        // Valid admin task creation persists exact BigDecimal amount
        MvcResult createdTaskRes = mockMvc.perform(post("/api/portal/tasks")
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "title", "ROC Annual MGT-7 Filing",
                    "description", "Prepare MGT-7 & AOC-4",
                    "clientId", primaryClient.getId(),
                    "assignedToId", employeeA.getId(),
                    "amount", new BigDecimal("7500.50")
                ))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.billingStatus").value("UNBILLED"))
            .andReturn();
        JsonNode createdTaskNode = objectMapper.readTree(createdTaskRes.getResponse().getContentAsString());
        assertThat(createdTaskNode.path("amount").decimalValue()).isEqualByComparingTo("7500.50");

        mockMvc.perform(get("/api/consultations/inquiries").session(adminSession))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.consultationsCount").value(1))
            .andExpect(jsonPath("$.recentConsultations[0].bookingId").value("DBC-2026-8888"));
    }

    @Test
    void adminBillingPersistsBigDecimalPrecisionAndExportsValidXlsxAndCsv() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.6");

        String createInvoiceJson = objectMapper.writeValueAsString(Map.of(
            "clientId", primaryClient.getId(),
            "taskId", employeeATask.getId(),
            "issueDate", "2026-11-29",
            "dueDate", "2026-12-15",
            "subtotal", new BigDecimal("12345.67"),
            "gstRate", new BigDecimal("18.00"),
            "notes", "Statutory GST reconciliation & advisory fee"
        ));

        // CSRF required for session-based billing mutations
        mockMvc.perform(post("/api/billing/invoices")
                .session(adminSession)
                .contentType(MediaType.APPLICATION_JSON)
                .content(createInvoiceJson))
            .andExpect(status().isForbidden());

        // 12345.67 * 18.00 / 100 = 2222.2206 -> 2222.22; total = 14567.89
        MvcResult createResult = mockMvc.perform(post("/api/billing/invoices")
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(createInvoiceJson))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("ISSUED"))
            .andReturn();

        JsonNode createdDto = objectMapper.readTree(createResult.getResponse().getContentAsString());
        assertThat(createdDto.path("subtotal").decimalValue()).isEqualByComparingTo("12345.67");
        assertThat(createdDto.path("gstRate").decimalValue()).isEqualByComparingTo("18.00");
        assertThat(createdDto.path("gstAmount").decimalValue()).isEqualByComparingTo("2222.22");
        assertThat(createdDto.path("totalAmount").decimalValue()).isEqualByComparingTo("14567.89");
        long invoiceId = createdDto.path("id").asLong();
        String invoiceNumber = createdDto.path("invoiceNumber").asString();

        Invoice persisted = invoiceRepository.findWithDetailsById(invoiceId).orElseThrow();
        assertThat(persisted.getSubtotal()).isEqualByComparingTo("12345.67");
        assertThat(persisted.getGstAmount()).isEqualByComparingTo("2222.22");
        assertThat(persisted.getTotalAmount()).isEqualByComparingTo("14567.89");

        Task updatedTask = taskRepository.findById(employeeATask.getId()).orElseThrow();
        assertThat(updatedTask.getBillingStatus()).isEqualTo(BillingStatus.INVOICED);
        assertThat(updatedTask.getInvoiceNumber()).isEqualTo(invoiceNumber);

        // Rounding HALF_UP check: 100.03 * 18% = 18.0054 -> 18.01; total = 118.04
        String roundingJson = objectMapper.writeValueAsString(Map.of(
            "clientId", primaryClient.getId(),
            "issueDate", "2026-11-29",
            "subtotal", new BigDecimal("100.03"),
            "gstRate", new BigDecimal("18.00")
        ));
        MvcResult roundingResult = mockMvc.perform(post("/api/billing/invoices")
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(roundingJson))
            .andExpect(status().isCreated())
            .andReturn();
        JsonNode roundedDto = objectMapper.readTree(roundingResult.getResponse().getContentAsString());
        assertThat(roundedDto.path("gstAmount").decimalValue()).isEqualByComparingTo("18.01");
        assertThat(roundedDto.path("totalAmount").decimalValue()).isEqualByComparingTo("118.04");

        // Verify XLSX export via Apache POI XSSFWorkbook
        MvcResult xlsxResult = mockMvc.perform(get("/api/billing/invoices/{id}/export-xlsx", invoiceId)
                .session(adminSession))
            .andExpect(status().isOk())
            .andExpect(content().contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("attachment")))
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString(".xlsx")))
            .andReturn();

        byte[] xlsxBytes = xlsxResult.getResponse().getContentAsByteArray();
        assertThat(xlsxBytes.length).isGreaterThan(100);

        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsxBytes))) {
            Sheet sheet = workbook.getSheet("Tax Invoice");
            assertThat(sheet).isNotNull();
            assertThat(sheet.getRow(4).getCell(1).getStringCellValue()).isEqualTo(invoiceNumber);
            assertThat(sheet.getRow(4).getCell(3).getStringCellValue()).isEqualTo("2026-11-29");
            assertThat(sheet.getRow(7).getCell(1).getStringCellValue()).isEqualTo("Brahmaputra Tea Estates Pvt Ltd");
            assertThat(sheet.getRow(8).getCell(1).getStringCellValue()).isEqualTo("AABCB1234F");
            assertThat(sheet.getRow(8).getCell(3).getStringCellValue()).isEqualTo("18AABCB1234F1Z5");
            assertThat(sheet.getRow(12).getCell(1).getStringCellValue()).contains("Q3 GSTR-3B Reconciliation");
            assertThat(sheet.getRow(12).getCell(3).getNumericCellValue()).isEqualTo(12345.67);
            assertThat(sheet.getRow(14).getCell(3).getNumericCellValue()).isEqualTo(18.00);

            FormulaEvaluator evaluator = workbook.getCreationHelper().createFormulaEvaluator();
            Cell subtotalFormulaCell = sheet.getRow(13).getCell(3);
            Cell gstFormulaCell = sheet.getRow(15).getCell(3);
            Cell totalFormulaCell = sheet.getRow(16).getCell(3);

            assertThat(subtotalFormulaCell.getNumericCellValue()).isEqualTo(12345.67);
            assertThat(gstFormulaCell.getNumericCellValue()).isEqualTo(2222.22);
            assertThat(totalFormulaCell.getNumericCellValue()).isEqualTo(14567.89);
            assertThat(evaluator.evaluate(gstFormulaCell).getNumberValue()).isEqualTo(2222.22);
            assertThat(evaluator.evaluate(totalFormulaCell).getNumberValue()).isEqualTo(14567.89);
        }

        // Verify single-invoice CSV export via Apache Commons CSV
        MvcResult singleCsvResult = mockMvc.perform(get("/api/billing/invoices/{id}/export-csv", invoiceId)
                .session(adminSession))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/csv"))
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("attachment")))
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString(".csv")))
            .andReturn();

        CSVFormat csvFormat = CSVFormat.DEFAULT.builder()
            .setHeader()
            .setSkipHeaderRecord(true)
            .get();

        String singleCsvText = singleCsvResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
        try (CSVParser parser = CSVParser.parse(singleCsvText, csvFormat)) {
            assertThat(parser.getHeaderNames()).containsExactly(
                "Invoice Number", "Issue Date", "Due Date", "Client Name",
                "PAN", "GSTIN", "Task Title", "Subtotal", "GST Rate",
                "GST Amount", "Total Amount", "Status"
            );
            List<CSVRecord> records = parser.getRecords();
            assertThat(records).hasSize(1);
            CSVRecord rec = records.getFirst();
            assertThat(rec.get("Invoice Number")).isEqualTo(invoiceNumber);
            assertThat(rec.get("Client Name")).isEqualTo("Brahmaputra Tea Estates Pvt Ltd");
            assertThat(rec.get("PAN")).isEqualTo("AABCB1234F");
            assertThat(rec.get("GSTIN")).isEqualTo("18AABCB1234F1Z5");
            assertThat(rec.get("Task Title")).isEqualTo("Q3 GSTR-3B Reconciliation");
            assertThat(rec.get("Subtotal")).isEqualTo("12345.67");
            assertThat(rec.get("GST Rate")).isEqualTo("18.00");
            assertThat(rec.get("GST Amount")).isEqualTo("2222.22");
            assertThat(rec.get("Total Amount")).isEqualTo("14567.89");
            assertThat(rec.get("Status")).isEqualTo("ISSUED");
        }

        // Verify all-invoices CSV export returns both persisted invoices
        MvcResult allCsvResult = mockMvc.perform(get("/api/billing/invoices/export-csv")
                .session(adminSession))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/csv"))
            .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("invoices.csv")))
            .andReturn();

        String allCsvText = allCsvResult.getResponse().getContentAsString(StandardCharsets.UTF_8);
        try (CSVParser parser = CSVParser.parse(allCsvText, csvFormat)) {
            List<CSVRecord> records = parser.getRecords();
            assertThat(records).hasSize(2);
        }

        // Verify audit trail recorded billing & export events
        mockMvc.perform(get("/api/portal/audit-events").session(adminSession))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("INVOICE_CREATED")))
            .andExpect(content().string(containsString("INVOICE_EXPORTED_XLSX")))
            .andExpect(content().string(containsString("INVOICE_EXPORTED_CSV")));
    }

    @Test
    void argon2idPiiEncryptionTotpMfaAndAdminBootstrapWorkEndToEnd() throws Exception {
        // Verify Argon2id password encoding
        assertThat(adminUser.getPasswordHash()).startsWith("{argon2}$argon2id$");

        // Verify Client PII at rest is encrypted with AES-256-GCM and blind-indexed
        Map<String, Object> rawClient = jdbcTemplate.queryForMap(
            "SELECT name, pan, gstin, phone, email, pan_hmac, phone_hmac FROM clients WHERE id = ?",
            primaryClient.getId());
        assertThat((String) rawClient.get("name")).startsWith("v1:").doesNotContain("Brahmaputra");
        assertThat((String) rawClient.get("pan")).startsWith("v1:").doesNotContain("AABCB1234F");
        assertThat((String) rawClient.get("gstin")).startsWith("v1:").doesNotContain("18AABCB");
        assertThat((String) rawClient.get("phone")).startsWith("v1:").doesNotContain("98640");
        assertThat((String) rawClient.get("email")).startsWith("v1:").doesNotContain("brahmaputratea");
        assertThat((String) rawClient.get("pan_hmac")).hasSize(64);
        assertThat((String) rawClient.get("phone_hmac")).hasSize(64);

        // Enroll TOTP MFA on employeeA
        String totpSecret = totpMfaService.generateSecret();
        employeeA.setTotpSecret(totpSecret);
        employeeA.setMfaEnabled(true);
        userRepository.save(employeeA);

        // Verify MFA cannot be bypassed via HTTP Basic Auth or pre-verified principal session
        String basicHeader = "Basic " + Base64.getEncoder().encodeToString(
                "associate.one:StaffPass#2026".getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(get("/api/portal/tasks").header(HttpHeaders.AUTHORIZATION, basicHeader))
            .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/portal/tasks").with(user(new FirmUserDetails(employeeA))))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error").value("TOTP MFA verification required."));

        MvcResult mfaLoginResult = mockMvc.perform(post("/portal/login")
                .with(csrf())
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"))
            .andReturn();

        MockHttpSession mfaSession = (MockHttpSession) mfaLoginResult.getRequest().getSession(false);
        assertThat(mfaSession).isNotNull();

        // Blocked while MFA pending
        mockMvc.perform(get("/api/portal/tasks").session(mfaSession))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.error").value("TOTP MFA verification required."));
        mockMvc.perform(get("/portal").session(mfaSession))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"));

        // Wrong TOTP rejected
        mockMvc.perform(post("/portal/mfa")
                .session(mfaSession)
                .with(csrf())
                .param("code", "000000"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa?error"));

        // Valid RFC 6238 TOTP unlocks portal
        String validCode = totpMfaService.generateCurrentCode(totpSecret, Instant.now().getEpochSecond());
        mockMvc.perform(post("/portal/mfa")
                .session(mfaSession)
                .with(csrf())
                .param("code", validCode))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal"));

        mockMvc.perform(get("/api/portal/tasks").session(mfaSession))
            .andExpect(status().isOk());

        // Verify encryption key ring rotation (v1 -> v2), legacy plaintext compatibility, and prod fail-fast
        byte[] key1Bytes = new byte[32];
        byte[] key2Bytes = new byte[32];
        new SecureRandom().nextBytes(key1Bytes);
        new SecureRandom().nextBytes(key2Bytes);
        String k1 = Base64.getEncoder().encodeToString(key1Bytes);
        String k2 = Base64.getEncoder().encodeToString(key2Bytes);

        assertThatThrownBy(() -> new PiiCryptoService("", "", "v1", "", false))
            .isInstanceOf(IllegalStateException.class);

        PiiCryptoService v1Crypto = new PiiCryptoService(k1, "", "v1", "prod-pepper-1", false);
        String v1Cipher = v1Crypto.encrypt("AABCB1234F");
        assertThat(v1Cipher).startsWith("v1:");
        String v1Hmac = v1Crypto.hmacSha256("AABCB1234F");

        PiiCryptoService v2Crypto = new PiiCryptoService(k2, "v1:" + k1 + ",v2:" + k2, "v2", "prod-pepper-1", false);
        assertThat(v2Crypto.decrypt(v1Cipher)).isEqualTo("AABCB1234F");
        assertThat(v2Crypto.hmacSha256("AABCB1234F")).isEqualTo(v1Hmac);
        String rotated = v2Crypto.rotateCiphertext(v1Cipher);
        assertThat(rotated).startsWith("v2:");
        assertThat(v2Crypto.decrypt(rotated)).isEqualTo("AABCB1234F");

        // Pre-V2 plaintext SQL row reads cleanly through JPA without crashing
        jdbcTemplate.update(
            "INSERT INTO clients (name, pan, phone, office_hub) VALUES (?, ?, ?, ?)",
            "Legacy Plaintext Client", "LEGACY123A", "+91 90000 11111", "guwahati");
        Client legacyLoaded = clientRepository.findAllByOrderByNameAsc().stream()
            .filter(c -> "Legacy Plaintext Client".equals(c.getName()))
            .findFirst().orElseThrow();
        assertThat(legacyLoaded.getPan()).isEqualTo("LEGACY123A");

        // Verify ClientIpResolver-based rate limiting uses remoteAddr after proxy translation and ignores raw CF headers
        RateLimitService isolatedLimiter = new RateLimitService(2, 60);
        PublicPostRateLimitFilter rateLimitFilter = new PublicPostRateLimitFilter(isolatedLimiter);
        org.springframework.mock.web.MockHttpServletRequest reqIp1 = new org.springframework.mock.web.MockHttpServletRequest("POST", "/api/consultations/book");
        reqIp1.setRemoteAddr("198.51.100.99");
        reqIp1.addHeader("CF-Connecting-IP", "203.0.113.1");
        org.springframework.mock.web.MockHttpServletRequest reqIp2 = new org.springframework.mock.web.MockHttpServletRequest("POST", "/api/consultations/book");
        reqIp2.setRemoteAddr("198.51.100.100");
        reqIp2.addHeader("CF-Connecting-IP", "203.0.113.1");
        org.springframework.mock.web.MockFilterChain chain = new org.springframework.mock.web.MockFilterChain();
        rateLimitFilter.doFilter(reqIp1, new org.springframework.mock.web.MockHttpServletResponse(), (req, res) -> {});
        rateLimitFilter.doFilter(reqIp1, new org.springframework.mock.web.MockHttpServletResponse(), (req, res) -> {});
        org.springframework.mock.web.MockHttpServletResponse blockedRes = new org.springframework.mock.web.MockHttpServletResponse();
        rateLimitFilter.doFilter(reqIp1, blockedRes, chain);
        assertThat(blockedRes.getStatus()).isEqualTo(429);
        org.springframework.mock.web.MockHttpServletResponse otherIpRes = new org.springframework.mock.web.MockHttpServletResponse();
        rateLimitFilter.doFilter(reqIp2, otherIpRes, (req, res) -> {});
        assertThat(otherIpRes.getStatus()).isEqualTo(200);

        // Verify AdminBootstrapRunner provisions initial ROLE_ADMIN on empty database
        vaultDocumentRepository.deleteAll();
        udinRepository.deleteAll();
        engagementRepository.deleteAll();
        invoiceRepository.deleteAll();
        taskRepository.deleteAll();
        userRepository.deleteAll();
        clientRepository.deleteAll();
        AdminBootstrapRunner runner = new AdminBootstrapRunner(
            userRepository, passwordEncoder, auditService,
            "bootstrap.partner", "StrongPartnerPass#2026", "Partner Bootstrap", false);
        runner.run(new DefaultApplicationArguments());

        User bootstrapped = userRepository.findByUsername("bootstrap.partner").orElseThrow();
        assertThat(bootstrapped.getRole()).isEqualTo("ROLE_ADMIN");
        assertThat(bootstrapped.getPasswordHash()).startsWith("{argon2}$argon2id$");
        assertThat(passwordEncoder.matches("StrongPartnerPass#2026", bootstrapped.getPasswordHash())).isTrue();
    }
}
