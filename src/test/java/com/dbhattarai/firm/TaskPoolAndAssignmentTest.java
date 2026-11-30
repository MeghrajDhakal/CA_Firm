package com.dbhattarai.firm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
import com.dbhattarai.firm.practice.NotificationOutbox;
import com.dbhattarai.firm.practice.NotificationOutboxRepository;
import com.dbhattarai.firm.practice.UdinRepository;
import com.dbhattarai.firm.practice.VaultDocumentRepository;
import com.dbhattarai.firm.security.AuditEvent;
import com.dbhattarai.firm.security.AuditEventRepository;
import com.dbhattarai.firm.security.MfaRecoveryCodeRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * Focused integration tests for task open pool visibility, atomic claiming/releasing,
 * per-employee active work cap, admin assignment control, and assignment outbox notifications.
 */
class TaskPoolAndAssignmentTest extends AbstractIntegrationTest {

    @Autowired private TaskRepository taskRepository;
    @Autowired private ClientRepository clientRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private MfaRecoveryCodeRepository recoveryCodeRepository;
    @Autowired private EngagementRepository engagementRepository;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private UdinRepository udinRepository;
    @Autowired private VaultDocumentRepository vaultDocumentRepository;
    @Autowired private NotificationOutboxRepository outboxRepository;
    @Autowired private AuditEventRepository auditEventRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    @Value("${app.tasks.max-active-per-employee:10}")
    private int maxActivePerEmployee;

    private User adminUser;
    private User employeeA;
    private User employeeB;
    private User clientUser;
    private Client client;

    @BeforeEach
    void seedTaskPoolData() {
        outboxRepository.deleteAll();
        vaultDocumentRepository.deleteAll();
        udinRepository.deleteAll();
        engagementRepository.deleteAll();
        invoiceRepository.deleteAll();
        taskRepository.deleteAll();
        recoveryCodeRepository.deleteAll();
        userRepository.deleteAll();
        clientRepository.deleteAll();
        auditEventRepository.deleteAll();

        adminUser = userRepository.save(new User(
            "partner.admin", passwordEncoder.encode("AdminPass#2026"), "CA Deepak Bhattarai", "ROLE_ADMIN"));
        employeeA = userRepository.save(new User(
            "associate.one", passwordEncoder.encode("StaffPass#2026"), "Ananya Das", "ROLE_EMPLOYEE"));
        employeeB = userRepository.save(new User(
            "associate.two", passwordEncoder.encode("StaffPass#2026"), "Bikash Bora", "ROLE_EMPLOYEE"));
        client = clientRepository.save(new Client(
            "Brahmaputra Tea Estates Pvt Ltd", "AABCB1234F", "18AABCB1234F1Z5",
            "+91 98640 11223", "accounts@brahmaputratea.in", "guwahati"));

        User cUser = new User("client.tea", passwordEncoder.encode("ClientPass#2026"), "Tea Director", "ROLE_CLIENT");
        cUser.setClientId(client.getId());
        clientUser = userRepository.save(cUser);
    }

    @Test
    void adminOpenPoolTaskVisibleInOpenEndpointOnlyAndExcludesEmployeeFinancialFields() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.1");
        MockHttpSession empSession = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.2");

        mockMvc.perform(post("/api/portal/tasks")
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "title", "GSTR-9C Later", "deadline", "2026-12-20",
                    "clientId", client.getId(), "amount", new BigDecimal("25000.00")))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.assignedToId").isEmpty());

        mockMvc.perform(post("/api/portal/tasks")
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "title", "TDS 26Q Sooner", "deadline", "2026-11-30",
                    "clientId", client.getId(), "amount", new BigDecimal("5000.00")))))
            .andExpect(status().isCreated());

        // Assigned tasks endpoint remains empty; open endpoint lists deadline-ordered EmployeeTaskDtos
        mockMvc.perform(get("/api/portal/tasks").session(empSession))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(0));

        MvcResult empOpen = mockMvc.perform(get("/api/portal/tasks/open").session(empSession))
            .andExpect(status().isOk()).andReturn();
        JsonNode openArr = objectMapper.readTree(empOpen.getResponse().getContentAsString());
        assertThat(openArr).hasSize(2);
        assertThat(openArr.get(0).path("title").asString()).isEqualTo("TDS 26Q Sooner");
        assertThat(openArr.get(0).has("amount")).isFalse();
        assertThat(openArr.get(0).has("billingStatus")).isFalse();
        assertThat(openArr.get(0).has("clientId")).isFalse();
        assertThat(openArr.get(0).has("assignedToId")).isFalse();

        // Admin receives full AdminTaskDto
        MvcResult adminOpen = mockMvc.perform(get("/api/portal/tasks/open").session(adminSession))
            .andExpect(status().isOk()).andReturn();
        JsonNode adminArr = objectMapper.readTree(adminOpen.getResponse().getContentAsString());
        assertThat(adminArr.get(0).hasNonNull("amount")).isTrue();
        assertThat(adminArr.get(0).get("assignedToId").isNull()).isTrue();
    }

    @Test
    void employeeClaimAndReleasePendingTaskUpdatesPoolAndAudits() throws Exception {
        Task poolTask = createPoolTask("Audit Workpaper Review", LocalDate.of(2026, 12, 5));
        MockHttpSession empASession = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.3");
        MockHttpSession empBSession = authenticateWithMfa(employeeB, "StaffPass#2026", "198.51.100.4");

        mockMvc.perform(post("/api/portal/tasks/{id}/claim", poolTask.getId()).session(empASession).with(csrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(poolTask.getId()));

        mockMvc.perform(get("/api/portal/tasks/open").session(empBSession))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(get("/api/portal/tasks").session(empASession))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));

        // Second claimer rejected (409); non-existent returns 404
        mockMvc.perform(post("/api/portal/tasks/{id}/claim", poolTask.getId()).session(empBSession).with(csrf()))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error").value(containsString("already taken")));
        mockMvc.perform(post("/api/portal/tasks/{id}/claim", 999999L).session(empBSession).with(csrf()))
            .andExpect(status().isNotFound());

        // Release PENDING returns to pool
        mockMvc.perform(post("/api/portal/tasks/{id}/release", poolTask.getId()).session(empASession).with(csrf()))
            .andExpect(status().isOk());
        mockMvc.perform(get("/api/portal/tasks").session(empASession))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mockMvc.perform(get("/api/portal/tasks/open").session(empBSession))
            .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1));

        assertThat(auditEventRepository.findAll()).extracting(AuditEvent::getAction)
            .contains("TASK_CLAIMED", "TASK_RELEASED");
    }

    @Test
    void releaseBlockedAfterWorkStartedOrByAnotherEmployee() throws Exception {
        Task poolTask = createPoolTask("Sec 44AB Vouching", LocalDate.of(2026, 12, 8));
        MockHttpSession empASession = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.5");
        MockHttpSession empBSession = authenticateWithMfa(employeeB, "StaffPass#2026", "198.51.100.6");

        mockMvc.perform(post("/api/portal/tasks/{id}/claim", poolTask.getId()).session(empASession).with(csrf()))
            .andExpect(status().isOk());
        mockMvc.perform(post("/api/portal/tasks/{id}/release", poolTask.getId()).session(empBSession).with(csrf()))
            .andExpect(status().isForbidden());

        mockMvc.perform(patch("/api/portal/tasks/{id}/status", poolTask.getId())
                .session(empASession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"IN_PROGRESS\"}"))
            .andExpect(status().isOk());

        mockMvc.perform(post("/api/portal/tasks/{id}/release", poolTask.getId()).session(empASession).with(csrf()))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error").value(containsString("already started")));
    }

    @Test
    void adminAssignReassignEnforcesEligibilityAuditsAndEnqueuesNonPiiOutbox() throws Exception {
        Task task = createPoolTask("ROC MGT-7 Filing", LocalDate.of(2026, 12, 18));
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.7");
        MockHttpSession empSession = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.8");

        // Employee forbidden; ROLE_CLIENT & disabled assignees rejected (400)
        mockMvc.perform(patch("/api/portal/tasks/{id}/assignee", task.getId())
                .session(empSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigneeId\":" + employeeA.getId() + "}"))
            .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/portal/tasks/{id}/assignee", task.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigneeId\":" + clientUser.getId() + "}"))
            .andExpect(status().isBadRequest());

        User disabledUser = userRepository.save(new User(
            "inactive.staff", passwordEncoder.encode("StaffPass#2026"), "Inactive", "ROLE_EMPLOYEE", false));
        mockMvc.perform(patch("/api/portal/tasks/{id}/assignee", task.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigneeId\":" + disabledUser.getId() + "}"))
            .andExpect(status().isBadRequest());

        // Assign -> employeeA, then reassign -> employeeB
        mockMvc.perform(patch("/api/portal/tasks/{id}/assignee", task.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigneeId\":" + employeeA.getId() + "}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.assignedToName").value("Ananya Das"));

        mockMvc.perform(patch("/api/portal/tasks/{id}/assignee", task.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigneeId\":" + employeeB.getId() + "}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.assignedToName").value("Bikash Bora"));

        List<NotificationOutbox> outboxEntries = outboxRepository.findAll();
        assertThat(outboxEntries).hasSize(2);
        for (NotificationOutbox entry : outboxEntries) {
            assertThat(entry.getSubject()).isEqualTo("Task assigned: ROC MGT-7 Filing, due 2026-12-18");
            assertThat(entry.getPayload())
                .doesNotContain("Brahmaputra")
                .doesNotContain("AABCB")
                .doesNotContain("25000");
        }

        // Unassign back to open pool
        mockMvc.perform(patch("/api/portal/tasks/{id}/assignee", task.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigneeId\":null}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.assignedToId").isEmpty());

        assertThat(auditEventRepository.findAll()).extracting(AuditEvent::getAction)
            .contains("TASK_ASSIGNED", "TASK_UNASSIGNED");
    }

    @Test
    void employeeClaimEnforcesActiveLimitWhileAdminAssignBypassesLimit() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.9");
        MockHttpSession empSession = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.10");

        List<Task> assigned = new ArrayList<>();
        for (int i = 1; i <= maxActivePerEmployee; i++) {
            Task t = createAssignedTask("Active Work #" + i, employeeA, TaskStatus.PENDING);
            assigned.add(t);
        }
        Task extraOpen = createPoolTask("Excess Open Task", LocalDate.of(2026, 12, 22));

        // Employee at maxActivePerEmployee cannot claim more (409)
        mockMvc.perform(post("/api/portal/tasks/{id}/claim", extraOpen.getId()).session(empSession).with(csrf()))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error").value(containsString("Active task limit")));

        // Admin CAN still assign beyond the limit
        mockMvc.perform(patch("/api/portal/tasks/{id}/assignee", extraOpen.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"assigneeId\":" + employeeA.getId() + "}"))
            .andExpect(status().isOk());

        // Completing two tasks drops active count to (limit - 1) so claiming another succeeds
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(patch("/api/portal/tasks/{id}/status", assigned.get(i).getId())
                    .session(empSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"status\":\"COMPLETED\"}"))
                .andExpect(status().isOk());
        }
        Task newOpen = createPoolTask("Claimable After Completion", LocalDate.of(2026, 12, 24));
        mockMvc.perform(post("/api/portal/tasks/{id}/claim", newOpen.getId()).session(empSession).with(csrf()))
            .andExpect(status().isOk());
    }

    @Test
    void concurrentClaimsAllowOneWinnerAndRespectActiveEmployeeLimit() throws Exception {
        MockHttpSession empASession = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.11");
        MockHttpSession empBSession = authenticateWithMfa(employeeB, "StaffPass#2026", "198.51.100.12");

        // Contention on a single open task across 8 threads
        Task contended = createPoolTask("Contended Task", LocalDate.of(2026, 12, 12));
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            CountDownLatch ready = new CountDownLatch(8);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                MockHttpSession s = (i % 2 == 0) ? empASession : empBSession;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return mockMvc.perform(post("/api/portal/tasks/{id}/claim", contended.getId())
                            .session(s).with(csrf()))
                        .andReturn().getResponse().getStatus();
                }));
            }
            ready.await();
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> f : futures) {
                statuses.add(f.get());
            }
            assertThat(statuses.stream().filter(s -> s == 200).count()).isEqualTo(1);
            assertThat(statuses.stream().filter(s -> s == 409).count()).isEqualTo(7);

            // Seed employeeA up to (limit - 2) active tasks, then race 5 claims across 5 separate open tasks
            long currentActive = taskRepository.countByAssignedToIdAndStatusNot(employeeA.getId(), TaskStatus.COMPLETED);
            long needed = Math.max(0, (maxActivePerEmployee - 2) - currentActive);
            for (int i = 0; i < needed; i++) {
                createAssignedTask("Preloaded #" + i, employeeA, TaskStatus.IN_PROGRESS);
            }
            List<Task> poolBatch = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                poolBatch.add(createPoolTask("Batch Open #" + i, LocalDate.of(2026, 12, 20).plusDays(i)));
            }

            CountDownLatch batchReady = new CountDownLatch(5);
            CountDownLatch batchStart = new CountDownLatch(1);
            List<Future<Integer>> limitFutures = new ArrayList<>();
            for (Task openItem : poolBatch) {
                Callable<Integer> claimCall = () -> {
                    batchReady.countDown();
                    batchStart.await();
                    return mockMvc.perform(post("/api/portal/tasks/{id}/claim", openItem.getId())
                            .session(empASession).with(csrf()))
                        .andReturn().getResponse().getStatus();
                };
                limitFutures.add(executor.submit(claimCall));
            }
            batchReady.await();
            batchStart.countDown();

            List<Integer> batchStatuses = new ArrayList<>();
            for (Future<Integer> f : limitFutures) {
                batchStatuses.add(f.get());
            }
            assertThat(batchStatuses.stream().filter(s -> s == 200).count()).isEqualTo(2);
            assertThat(batchStatuses.stream().filter(s -> s == 409).count()).isEqualTo(3);
            assertThat(taskRepository.countByAssignedToIdAndStatusNot(employeeA.getId(), TaskStatus.COMPLETED))
                .isEqualTo(maxActivePerEmployee);
        } finally {
            executor.shutdownNow();
        }
    }

    private Task createPoolTask(String title, LocalDate deadline) {
        return createAssignedTask(title, null, TaskStatus.PENDING, deadline);
    }

    private Task createAssignedTask(String title, User assignee, TaskStatus status) {
        return createAssignedTask(title, assignee, status, LocalDate.of(2026, 12, 15));
    }

    private Task createAssignedTask(String title, User assignee, TaskStatus status, LocalDate deadline) {
        Task task = new Task();
        task.setTitle(title);
        task.setStatus(status);
        task.setDeadline(deadline);
        task.setClient(client);
        task.setAssignedTo(assignee);
        task.setAmount(new BigDecimal("12000.00"));
        task.setBillingStatus(BillingStatus.UNBILLED);
        return taskRepository.save(task);
    }
}
