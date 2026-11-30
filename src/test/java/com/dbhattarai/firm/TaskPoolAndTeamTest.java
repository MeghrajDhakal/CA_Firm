package com.dbhattarai.firm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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
import com.dbhattarai.firm.practice.VaultDocument;
import com.dbhattarai.firm.practice.VaultDocumentRepository;
import com.dbhattarai.firm.publicsite.repository.ConsultationRepository;
import com.dbhattarai.firm.publicsite.repository.QuickCallbackRepository;
import com.dbhattarai.firm.security.AuditEvent;
import com.dbhattarai.firm.security.AuditEventRepository;
import com.dbhattarai.firm.security.PiiCryptoService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * Integration tests for the task open pool, concurrent atomic claims, team management,
 * immediate disabled-user session revocation, and security hardening fixes (4a-4d).
 */
class TaskPoolAndTeamTest extends AbstractIntegrationTest {

    @Autowired
    private TaskRepository taskRepository;

    @Autowired
    private ClientRepository clientRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EngagementRepository engagementRepository;

    @Autowired
    private InvoiceRepository invoiceRepository;

    @Autowired
    private UdinRepository udinRepository;

    @Autowired
    private VaultDocumentRepository vaultDocumentRepository;

    @Autowired
    private NotificationOutboxRepository outboxRepository;

    @Autowired
    private ConsultationRepository consultationRepository;

    @Autowired
    private QuickCallbackRepository quickCallbackRepository;

    @Autowired
    private AuditEventRepository auditEventRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Value("${app.vault.storage-dir}")
    private String vaultStorageDir;

    private User adminUser;
    private User employeeA;
    private User employeeB;
    private User clientUser;
    private Client client;

    @BeforeEach
    void seedPoolAndTeamData() {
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

        client = clientRepository.save(new Client(
            "Brahmaputra Tea Estates Pvt Ltd",
            "AABCB1234F",
            "18AABCB1234F1Z5",
            "+91 98640 11223",
            "accounts@brahmaputratea.in",
            "guwahati"
        ));

        User cUser = new User(
            "client.tea",
            passwordEncoder.encode("ClientPass#2026"),
            "Tea Director",
            "ROLE_CLIENT"
        );
        cUser.setClientId(client.getId());
        clientUser = userRepository.save(cUser);
    }

    @Test
    void openPoolClaimReleaseAndAdminAssignmentEnforceIsolationAndAudit() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.101");
        MockHttpSession empASession = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.102");
        MockHttpSession empBSession = authenticateWithMfa(employeeB, "StaffPass#2026", "198.51.100.103");

        // Admin creates unassigned task -> placed in open pool
        MvcResult createPoolRes = mockMvc.perform(post("/api/portal/tasks")
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "title", "GSTR-9C Reconciliation",
                    "description", "Annual GST audit schedule",
                    "deadline", "2026-12-20",
                    "clientId", client.getId(),
                    "amount", new BigDecimal("25000.00")
                ))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.assignedToId").isEmpty())
            .andExpect(jsonPath("$.assignedToName").isEmpty())
            .andReturn();

        long poolTaskId = objectMapper.readTree(createPoolRes.getResponse().getContentAsString())
            .path("id").asLong();

        // Also create an earlier deadline open task and verify deadline ascending order
        MvcResult urgentPoolRes = mockMvc.perform(post("/api/portal/tasks")
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "title", "TDS 26Q Quarterly Return",
                    "deadline", "2026-11-30",
                    "clientId", client.getId(),
                    "amount", new BigDecimal("5000.00")
                ))))
            .andExpect(status().isCreated())
            .andReturn();
        long urgentTaskId = objectMapper.readTree(urgentPoolRes.getResponse().getContentAsString())
            .path("id").asLong();

        // Employee /tasks does NOT include open-pool tasks
        mockMvc.perform(get("/api/portal/tasks").session(empASession))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));

        // Employee /tasks/open returns strictly EmployeeTaskDto ordered by deadline
        MvcResult empOpenRes = mockMvc.perform(get("/api/portal/tasks/open").session(empASession))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode empOpenArr = objectMapper.readTree(empOpenRes.getResponse().getContentAsString());
        assertThat(empOpenArr).hasSize(2);
        assertThat(empOpenArr.get(0).path("id").asLong()).isEqualTo(urgentTaskId);
        assertThat(empOpenArr.get(1).path("id").asLong()).isEqualTo(poolTaskId);
        assertThat(empOpenArr.get(0).has("amount")).isFalse();
        assertThat(empOpenArr.get(0).has("billingStatus")).isFalse();
        assertThat(empOpenArr.get(0).has("invoiceNumber")).isFalse();
        assertThat(empOpenArr.get(0).has("clientId")).isFalse();
        assertThat(empOpenArr.get(0).has("assignedToId")).isFalse();

        // Admin /tasks/open returns AdminTaskDto with amount & null assignee
        MvcResult adminOpenRes = mockMvc.perform(get("/api/portal/tasks/open").session(adminSession))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode adminOpenArr = objectMapper.readTree(adminOpenRes.getResponse().getContentAsString());
        assertThat(adminOpenArr).hasSize(2);
        assertThat(adminOpenArr.get(0).hasNonNull("amount")).isTrue();
        assertThat(adminOpenArr.get(0).get("assignedToId").isNull()).isTrue();

        // EmployeeA claims urgentTaskId -> removed from open, visible in EmployeeA /tasks
        MvcResult claimRes = mockMvc.perform(post("/api/portal/tasks/{id}/claim", urgentTaskId)
                .session(empASession)
                .with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(urgentTaskId))
            .andReturn();
        JsonNode claimedNode = objectMapper.readTree(claimRes.getResponse().getContentAsString());
        assertThat(claimedNode.has("amount")).isFalse();

        mockMvc.perform(get("/api/portal/tasks/open").session(empASession))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(get("/api/portal/tasks").session(empASession))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1));

        // Second claimer gets 409 Conflict; nonexistent task gets 404
        mockMvc.perform(post("/api/portal/tasks/{id}/claim", urgentTaskId)
                .session(empBSession)
                .with(csrf()))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error").value(containsString("already taken")));

        mockMvc.perform(post("/api/portal/tasks/{id}/claim", 999999L)
                .session(empBSession)
                .with(csrf()))
            .andExpect(status().isNotFound());

        // EmployeeB cannot release EmployeeA's task (403)
        mockMvc.perform(post("/api/portal/tasks/{id}/release", urgentTaskId)
                .session(empBSession)
                .with(csrf()))
            .andExpect(status().isForbidden());

        // EmployeeA releases PENDING task back to open pool
        mockMvc.perform(post("/api/portal/tasks/{id}/release", urgentTaskId)
                .session(empASession)
                .with(csrf()))
            .andExpect(status().isOk());

        mockMvc.perform(get("/api/portal/tasks").session(empASession))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(get("/api/portal/tasks/open").session(empASession))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(2));

        // Reclaim and move to IN_PROGRESS -> release blocked with 409
        mockMvc.perform(post("/api/portal/tasks/{id}/claim", urgentTaskId)
                .session(empASession)
                .with(csrf()))
            .andExpect(status().isOk());
        mockMvc.perform(patch("/api/portal/tasks/{id}/status", urgentTaskId)
                .session(empASession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"IN_PROGRESS\"}"))
            .andExpect(status().isOk());
        mockMvc.perform(post("/api/portal/tasks/{id}/release", urgentTaskId)
                .session(empASession)
                .with(csrf()))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error").value(containsString("already started")));

        // Assignee validation: reject non-admin calling /assignee (403)
        mockMvc.perform(patch("/api/portal/tasks/{id}/assignee", urgentTaskId)
                .session(empASession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigneeId\":" + employeeB.getId() + "}"))
            .andExpect(status().isForbidden());

        // Reject assigning to ROLE_CLIENT or disabled user or nonexistent user (400)
        mockMvc.perform(patch("/api/portal/tasks/{id}/assignee", poolTaskId)
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigneeId\":" + clientUser.getId() + "}"))
            .andExpect(status().isBadRequest());

        User disabledStaff = userRepository.save(new User(
            "associate.disabled",
            passwordEncoder.encode("StaffPass#2026"),
            "Inactive Staff",
            "ROLE_EMPLOYEE",
            false
        ));
        mockMvc.perform(post("/api/portal/tasks")
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "title", "Invalid Disabled Assignee Task",
                    "clientId", client.getId(),
                    "assignedToId", disabledStaff.getId(),
                    "amount", 100
                ))))
            .andExpect(status().isBadRequest());

        // Admin reassigns urgentTaskId from employeeA to employeeB, then unassigns back to open pool
        mockMvc.perform(patch("/api/portal/tasks/{id}/assignee", urgentTaskId)
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigneeId\":" + employeeB.getId() + "}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.assignedToId").value(employeeB.getId()))
            .andExpect(jsonPath("$.assignedToName").value("Bikash Bora"));

        mockMvc.perform(patch("/api/portal/tasks/{id}/assignee", urgentTaskId)
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigneeId\":null}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.assignedToId").isEmpty())
            .andExpect(jsonPath("$.assignedToName").isEmpty());

        // Claiming COMPLETED task rejected cleanly with 409
        Task completedPool = new Task();
        completedPool.setTitle("Already Completed Pool Item");
        completedPool.setStatus(TaskStatus.COMPLETED);
        completedPool.setClient(client);
        completedPool.setAssignedTo(null);
        completedPool.setAmount(BigDecimal.ZERO);
        completedPool.setBillingStatus(BillingStatus.UNBILLED);
        completedPool = taskRepository.save(completedPool);

        mockMvc.perform(post("/api/portal/tasks/{id}/claim", completedPool.getId())
                .session(empASession)
                .with(csrf()))
            .andExpect(status().isConflict());

        List<AuditEvent> events = auditEventRepository.findAll();
        assertThat(events).extracting(AuditEvent::getAction)
            .contains("TASK_CREATED", "TASK_CLAIMED", "TASK_RELEASED", "TASK_ASSIGNED", "TASK_UNASSIGNED");
        assertThat(events).filteredOn(e -> "TASK_ASSIGNED".equals(e.getAction()))
            .anyMatch(e -> e.getDetails() != null
                && e.getDetails().contains("associate.one")
                && e.getDetails().contains("associate.two"));
        assertThat(events).filteredOn(e -> "TASK_UNASSIGNED".equals(e.getAction()))
            .anyMatch(e -> e.getDetails() != null && e.getDetails().contains("-> open pool"));
    }

    @Test
    void concurrentClaimAcrossEightThreadsAllowsExactlyOneWinner() throws Exception {
        Task openTask = new Task();
        openTask.setTitle("High Contention Audit Deliverable");
        openTask.setStatus(TaskStatus.PENDING);
        openTask.setClient(client);
        openTask.setAssignedTo(null);
        openTask.setAmount(new BigDecimal("15000.00"));
        openTask.setBillingStatus(BillingStatus.UNBILLED);
        openTask = taskRepository.save(openTask);
        final long taskId = openTask.getId();

        MockHttpSession empASession = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.111");
        MockHttpSession empBSession = authenticateWithMfa(employeeB, "StaffPass#2026", "198.51.100.112");

        int threadCount = 8;
        CountDownLatch readyLatch = new CountDownLatch(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < threadCount; i++) {
                final MockHttpSession session = (i % 2 == 0) ? empASession : empBSession;
                Callable<Integer> claimCall = () -> {
                    readyLatch.countDown();
                    startLatch.await();
                    return mockMvc.perform(post("/api/portal/tasks/{id}/claim", taskId)
                            .session(session)
                            .with(csrf()))
                        .andReturn()
                        .getResponse()
                        .getStatus();
                };
                futures.add(executor.submit(claimCall));
            }
            readyLatch.await();
            startLatch.countDown();

            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get());
            }

            long winners = statuses.stream().filter(s -> s == 200).count();
            long conflicts = statuses.stream().filter(s -> s == 409).count();
            assertThat(winners).isEqualTo(1);
            assertThat(conflicts).isEqualTo(threadCount - 1);

            Task persisted = taskRepository.findWithDetailsById(taskId).orElseThrow();
            assertThat(persisted.getAssignedTo()).isNotNull();
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void teamManagementDisabledSessionRevocationAndPasswordRotationWorkEndToEnd() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.121");
        MockHttpSession empASession = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.122");

        // Assign one open task to employeeA to verify openTaskCount
        Task empTask = new Task();
        empTask.setTitle("Open Tax Filing");
        empTask.setStatus(TaskStatus.PENDING);
        empTask.setClient(client);
        empTask.setAssignedTo(employeeA);
        empTask.setAmount(new BigDecimal("1000.00"));
        empTask.setBillingStatus(BillingStatus.UNBILLED);
        taskRepository.save(empTask);

        // Employee blocked from all admin /users endpoints (403)
        mockMvc.perform(get("/api/portal/users").session(empASession))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/portal/users")
                .session(empASession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"x.user\",\"fullName\":\"X\",\"role\":\"EMPLOYEE\",\"password\":\"ValidPass#2026\"}"))
            .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/portal/users/{id}/enabled", employeeB.getId())
                .session(empASession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}"))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/portal/users/{id}/password", employeeB.getId())
                .session(empASession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"newPassword\":\"ResetPass#2026\"}"))
            .andExpect(status().isForbidden());

        // Admin lists staff roster with zero secret/hash leakage and accurate openTaskCount
        MvcResult usersRes = mockMvc.perform(get("/api/portal/users").session(adminSession))
            .andExpect(status().isOk())
            .andReturn();
        String usersBody = usersRes.getResponse().getContentAsString();
        assertThat(usersBody)
            .doesNotContain("totpSecret")
            .doesNotContain("passwordHash")
            .doesNotContain("$argon2id$");
        JsonNode usersArr = objectMapper.readTree(usersBody);
        assertThat(usersArr).hasSize(3);
        for (JsonNode u : usersArr) {
            if ("associate.one".equals(u.path("username").asString())) {
                assertThat(u.path("openTaskCount").asLong()).isEqualTo(1L);
            }
        }

        // Reject case-insensitive duplicate username (409) & short password (400)
        mockMvc.perform(post("/api/portal/users")
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "username", "ASSOCIATE.ONE",
                    "fullName", "Duplicate",
                    "role", "EMPLOYEE",
                    "password", "LongValidPass#2026"
                ))))
            .andExpect(status().isConflict());

        mockMvc.perform(post("/api/portal/users")
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "username", "short.pass",
                    "fullName", "Short PW",
                    "role", "EMPLOYEE",
                    "password", "short"
                ))))
            .andExpect(status().isBadRequest());

        // Create new staff member -> must enroll MFA on first sign-in before accessing portal/API
        mockMvc.perform(post("/api/portal/users")
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "username", "associate.three",
                    "fullName", "Neha Sarma",
                    "role", "EMPLOYEE",
                    "password", "NewStaffPass#2026"
                ))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.enabled").value(true))
            .andExpect(jsonPath("$.mfaEnabled").value(false));

        MvcResult newLogin = mockMvc.perform(post("/portal/login")
                .with(csrf())
                .with(req -> {
                    req.setRemoteAddr("198.51.100.123");
                    return req;
                })
                .param("username", "associate.three")
                .param("password", "NewStaffPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"))
            .andReturn();
        MockHttpSession newSession = (MockHttpSession) newLogin.getRequest().getSession(false);

        mockMvc.perform(get("/portal").session(newSession))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"));
        mockMvc.perform(get("/api/portal/tasks").session(newSession))
            .andExpect(status().isForbidden());

        mockMvc.perform(get("/portal/mfa").session(newSession))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("mfaEnrollmentSecret")));

        User createdStaff = userRepository.findByUsernameIgnoreCase("associate.three").orElseThrow();
        String newTotp = totpMfaService.generateCurrentCode(createdStaff.getTotpSecret(), Instant.now().getEpochSecond());
        mockMvc.perform(post("/portal/mfa")
                .session(newSession)
                .with(csrf())
                .with(req -> {
                    req.setRemoteAddr("198.51.100.123");
                    return req;
                })
                .param("code", newTotp))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal"));
        mockMvc.perform(get("/api/portal/tasks").session(newSession))
            .andExpect(status().isOk());

        // Admin cannot disable own account (400)
        mockMvc.perform(patch("/api/portal/users/{id}/enabled", adminUser.getId())
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}"))
            .andExpect(status().isBadRequest());

        // Admin disables employeeA while employeeA already holds an active MFA-verified session!
        mockMvc.perform(patch("/api/portal/users/{id}/enabled", employeeA.getId())
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(false))
            .andExpect(jsonPath("$.openTaskCount").value(1));

        // Immediate revocation on next API request AND page request
        mockMvc.perform(get("/api/portal/tasks").session(empASession))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.success").value(false));

        MockHttpSession empPageSession = authenticateWithMfa(employeeB, "StaffPass#2026", "198.51.100.124");
        mockMvc.perform(patch("/api/portal/users/{id}/enabled", employeeB.getId())
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}"))
            .andExpect(status().isOk());
        mockMvc.perform(get("/portal").session(empPageSession))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/login?disabled"));

        // Disabled user cannot log in cleanly; re-enabling works
        mockMvc.perform(post("/portal/login")
                .with(csrf())
                .with(req -> {
                    req.setRemoteAddr("198.51.100.125");
                    return req;
                })
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/login?error"));

        mockMvc.perform(patch("/api/portal/users/{id}/enabled", employeeA.getId())
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":true}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(true));

        // Self password rotation validation & success
        mockMvc.perform(post("/api/portal/me/password")
                .session(newSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "currentPassword", "WrongCurrent#2026",
                    "newPassword", "RotatedPass#2026"
                ))))
            .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/portal/me/password")
                .session(newSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "currentPassword", "NewStaffPass#2026",
                    "newPassword", "NewStaffPass#2026"
                ))))
            .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/portal/me/password")
                .session(newSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "currentPassword", "NewStaffPass#2026",
                    "newPassword", "RotatedStaffPass#2026"
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true));

        // Old password no longer authenticates; new password works
        mockMvc.perform(post("/portal/login")
                .with(csrf())
                .with(req -> {
                    req.setRemoteAddr("198.51.100.128");
                    return req;
                })
                .param("username", "associate.three")
                .param("password", "NewStaffPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/login?error"));

        authenticateWithMfa(createdStaff, "RotatedStaffPass#2026", "198.51.100.126");

        // Admin password reset works
        mockMvc.perform(post("/api/portal/users/{id}/password", employeeA.getId())
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "newPassword", "AdminResetPass#2026"
                ))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true));

        authenticateWithMfa(employeeA, "AdminResetPass#2026", "198.51.100.127");

        List<AuditEvent> events = auditEventRepository.findAll();
        assertThat(events).extracting(AuditEvent::getAction)
            .contains("USER_CREATED", "USER_DISABLED", "USER_ENABLED", "OWN_PASSWORD_CHANGED", "USER_PASSWORD_RESET");
    }

    @Test
    void securityFixes4aThrough4dAndPortalAssetsVerifiedEndToEnd() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.131");

        // 4a: Consultation with "v1:" prefix must always encrypt and round-trip without error
        mockMvc.perform(post("/api/consultations/book")
                .with(req -> {
                    req.setRemoteAddr("198.51.100.132");
                    return req;
                })
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "clientName", "v1:NotBase64Prefix!!!",
                    "clientPhone", "+91 98765 43210",
                    "practiceArea", "gst",
                    "office", "guwahati",
                    "mode", "in_person",
                    "notes", "v1:FakeHeaderPayload"
                ))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.booking.clientName").value("v1:NotBase64Prefix!!!"))
            .andExpect(jsonPath("$.booking.notes").value("v1:FakeHeaderPayload"));

        Map<String, Object> rawRow = jdbcTemplate.queryForMap(
            "SELECT client_name, notes FROM consultations LIMIT 1");
        assertThat((String) rawRow.get("client_name"))
            .startsWith("v1:")
            .isNotEqualTo("v1:NotBase64Prefix!!!");
        assertThat((String) rawRow.get("notes"))
            .startsWith("v1:")
            .isNotEqualTo("v1:FakeHeaderPayload");

        mockMvc.perform(get("/api/consultations/inquiries").session(adminSession))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.recentConsultations[0].clientName").value("v1:NotBase64Prefix!!!"))
            .andExpect(jsonPath("$.recentConsultations[0].notes").value("v1:FakeHeaderPayload"));

        // 4b: Vault binary blob versioning & key rotation compatibility
        byte[] pdfBytes = "%PDF-1.4\n1 0 obj\n<< /Type /Catalog >>\nendobj\n".getBytes(StandardCharsets.US_ASCII);
        MockMultipartFile validPdf = new MockMultipartFile("file", "vault-versioned.pdf", "application/pdf", pdfBytes);
        MvcResult uploadRes = mockMvc.perform(multipart("/api/portal/vault/upload")
                .file(validPdf)
                .param("clientId", String.valueOf(client.getId()))
                .session(adminSession)
                .with(csrf()))
            .andExpect(status().isCreated())
            .andReturn();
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

        byte[] v1TaggedBlob = v1Crypto.encryptVersionedBlob(pdfBytes);
        byte[] v1LegacyUntaggedBlob = v1Crypto.encryptBytes(pdfBytes);
        byte[] v2TaggedBlob = v2Crypto.encryptVersionedBlob(pdfBytes);
        assertThat(v2Crypto.decryptVersionedBlob(v1TaggedBlob)).isEqualTo(pdfBytes);
        assertThat(v2Crypto.decryptVersionedBlob(v1LegacyUntaggedBlob)).isEqualTo(pdfBytes);
        assertThat(v2Crypto.decryptVersionedBlob(v2TaggedBlob)).isEqualTo(pdfBytes);

        // 4c: Enrolled MFA user cannot reset/overwrite TOTP without current valid code
        adminUser = userRepository.findById(adminUser.getId()).orElseThrow();
        String originalSecret = adminUser.getTotpSecret();
        assertThat(originalSecret).isNotBlank();
        mockMvc.perform(post("/api/portal/mfa/enroll")
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/portal/mfa/enroll")
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentCode\":\"000000\"}"))
            .andExpect(status().isForbidden());

        User adminAfterBlockedEnroll = userRepository.findById(adminUser.getId()).orElseThrow();
        assertThat(adminAfterBlockedEnroll.isMfaEnabled()).isTrue();
        assertThat(adminAfterBlockedEnroll.getTotpSecret()).isEqualTo(originalSecret);

        String validAdminCode = totpMfaService.generateCurrentCode(originalSecret, Instant.now().getEpochSecond());
        MvcResult reEnrollRes = mockMvc.perform(post("/api/portal/mfa/enroll")
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentCode\":\"" + validAdminCode + "\"}"))
            .andExpect(status().isOk())
            .andReturn();
        String rotatedSecret = objectMapper.readTree(reEnrollRes.getResponse().getContentAsString())
            .path("secret").asString();
        String confirmCode = totpMfaService.generateCurrentCode(rotatedSecret, Instant.now().getEpochSecond());
        mockMvc.perform(post("/api/portal/mfa/confirm")
                .session(adminSession)
                .with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + confirmCode + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.mfaEnabled").value(true));

        // 4d: Per-IP and per-username rate limiting on /portal/login and /portal/mfa
        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/portal/login")
                    .with(csrf())
                    .with(req -> {
                        req.setRemoteAddr("198.51.100.200");
                        return req;
                    })
                    .param("username", "associate.two")
                    .param("password", "WrongPassword!"))
                .andExpect(status().is3xxRedirection());
        }
        mockMvc.perform(post("/portal/login")
                .with(csrf())
                .with(req -> {
                    req.setRemoteAddr("198.51.100.200");
                    return req;
                })
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andExpect(status().isTooManyRequests())
            .andExpect(header().exists("Retry-After"));

        // Per-username lockout triggered even from a brand new IP
        mockMvc.perform(post("/portal/login")
                .with(csrf())
                .with(req -> {
                    req.setRemoteAddr("198.51.100.201");
                    return req;
                })
                .param("username", "associate.two")
                .param("password", "StaffPass#2026"))
            .andExpect(status().isTooManyRequests())
            .andExpect(header().exists("Retry-After"));

        // MFA verification endpoint rate-limit (429 + Retry-After)
        employeeB.setTotpSecret(totpMfaService.generateSecret());
        employeeB.setMfaEnabled(true);
        userRepository.save(employeeB);
        rateLimitService.clearBuckets();

        MvcResult mfaPendingLogin = mockMvc.perform(post("/portal/login")
                .with(csrf())
                .with(req -> {
                    req.setRemoteAddr("198.51.100.202");
                    return req;
                })
                .param("username", "associate.two")
                .param("password", "StaffPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"))
            .andReturn();
        MockHttpSession mfaPendingSession = (MockHttpSession) mfaPendingLogin.getRequest().getSession(false);

        for (int i = 0; i < 5; i++) {
            mockMvc.perform(post("/portal/mfa")
                    .session(mfaPendingSession)
                    .with(csrf())
                    .with(req -> {
                        req.setRemoteAddr("198.51.100.202");
                        return req;
                    })
                    .param("code", "000000"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/portal/mfa?error"));
        }
        mockMvc.perform(post("/portal/mfa")
                .session(mfaPendingSession)
                .with(csrf())
                .with(req -> {
                    req.setRemoteAddr("198.51.100.202");
                    return req;
                })
                .param("code", "000000"))
            .andExpect(status().isTooManyRequests())
            .andExpect(header().exists("Retry-After"));

        // Static portal assets served & XSS-safe JS
        byte[] expectedCss = Files.readAllBytes(Path.of("src/main/resources/static/css/portal.css"));
        mockMvc.perform(get("/css/portal.css"))
            .andExpect(status().isOk())
            .andExpect(content().bytes(expectedCss));

        String portalJs = Files.readString(Path.of("src/main/resources/static/js/portal.js"), StandardCharsets.UTF_8);
        assertThat(portalJs).doesNotContain("innerHTML");

        // Role-specific dashboard UI separation
        MockHttpSession empSession = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.203");
        mockMvc.perform(get("/portal").session(empSession))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("css/portal.css")))
            .andExpect(content().string(containsString("employeeTaskWorkspace")))
            .andExpect(content().string(not(containsString("adminTeamCard"))));

        mockMvc.perform(get("/portal").session(adminSession))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("adminAllTasksCard")))
            .andExpect(content().string(containsString("adminCreateTaskCard")))
            .andExpect(content().string(containsString("adminTeamCard")))
            .andExpect(content().string(not(containsString("employeeTaskWorkspace"))));
    }
}
