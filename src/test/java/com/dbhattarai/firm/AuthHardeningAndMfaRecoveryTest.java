package com.dbhattarai.firm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dbhattarai.firm.billing.InvoiceRepository;
import com.dbhattarai.firm.portal.ClientRepository;
import com.dbhattarai.firm.portal.TaskRepository;
import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import com.dbhattarai.firm.practice.EngagementRepository;
import com.dbhattarai.firm.practice.NotificationOutbox;
import com.dbhattarai.firm.practice.NotificationOutboxRepository;
import com.dbhattarai.firm.practice.UdinRepository;
import com.dbhattarai.firm.practice.VaultDocumentRepository;
import com.dbhattarai.firm.security.AuditEvent;
import com.dbhattarai.firm.security.AuditEventRepository;
import com.dbhattarai.firm.security.AuditService;
import com.dbhattarai.firm.security.AuthRateLimitFilter;
import com.dbhattarai.firm.security.MfaRecoveryCode;
import com.dbhattarai.firm.security.MfaRecoveryCodeRepository;
import com.dbhattarai.firm.security.RateLimitService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * Focused integration tests for failure-only (username, IP) + IP-spray auth rate limiting,
 * single-use recovery code lifecycle, recovery code regeneration, and admin MFA resets.
 */
class AuthHardeningAndMfaRecoveryTest extends AbstractIntegrationTest {

    private static final Pattern RECOVERY_CODE_HTML_PATTERN =
        Pattern.compile("<code class=\"recovery-code-item\">([A-Z0-9-]+)</code>");

    @Autowired private UserRepository userRepository;
    @Autowired private MfaRecoveryCodeRepository recoveryCodeRepository;
    @Autowired private TaskRepository taskRepository;
    @Autowired private ClientRepository clientRepository;
    @Autowired private EngagementRepository engagementRepository;
    @Autowired private InvoiceRepository invoiceRepository;
    @Autowired private UdinRepository udinRepository;
    @Autowired private VaultDocumentRepository vaultDocumentRepository;
    @Autowired private NotificationOutboxRepository outboxRepository;
    @Autowired private AuditEventRepository auditEventRepository;
    @Autowired private AuditService auditService;
    @Autowired private PasswordEncoder passwordEncoder;

    @Value("${app.rate-limit.auth.user-ip-capacity:5}")
    private int userIpCapacity;

    @Value("${app.rate-limit.auth.ip-capacity:30}")
    private int ipCapacity;

    @Value("${app.rate-limit.auth.username-global-capacity:20}")
    private int usernameGlobalCapacity;

    private User adminUser;
    private User employeeA;

    @BeforeEach
    void seedAuthUsers() {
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
    }

    @Test
    void sixOfficeLoginsFromOneIpNeverRateLimitAndIpALockDoesNotBlockIpB() throws Exception {
        // 6 different staff logging in cleanly from one shared office IP must never hit 429
        for (int i = 1; i <= 6; i++) {
            userRepository.save(new User(
                "office.staff." + i, passwordEncoder.encode("OfficePass#2026"),
                "Staff " + i, "ROLE_EMPLOYEE"));
            mockMvc.perform(post("/portal/login").with(csrf())
                    .with(req -> { req.setRemoteAddr("203.0.113.10"); return req; })
                    .param("username", "office.staff." + i)
                    .param("password", "OfficePass#2026"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/portal/mfa"));
        }

        // 5 failures for admin & employeeA from attacker IP A lock out ONLY (user, IP A), never IP B
        for (int i = 0; i < userIpCapacity; i++) {
            mockMvc.perform(post("/portal/login").with(csrf())
                    .with(req -> { req.setRemoteAddr("198.51.100.70"); return req; })
                    .param("username", "partner.admin")
                    .param("password", "WrongPass#2026"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/portal/login?error"));
        }
        mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.70"); return req; })
                .param("username", "partner.admin")
                .param("password", "AdminPass#2026"))
            .andExpect(status().isTooManyRequests())
            .andExpect(header().exists("Retry-After"));

        // Different IP (IP B) still logs admin in cleanly without lockout
        mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.71"); return req; })
                .param("username", "partner.admin")
                .param("password", "AdminPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"));

        // Spraying across distinct usernames from IP C triggers the IP-level cap (30 failures)
        for (int i = 0; i < ipCapacity; i++) {
            mockMvc.perform(post("/portal/login").with(csrf())
                    .with(req -> { req.setRemoteAddr("198.51.100.72"); return req; })
                    .param("username", "spray.user." + i)
                    .param("password", "WrongPass#2026"))
                .andExpect(status().is3xxRedirection());
        }
        mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.72"); return req; })
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andExpect(status().isTooManyRequests())
            .andExpect(header().exists("Retry-After"));

        List<AuditEvent> events = auditEventRepository.findAll();
        assertThat(events).extracting(AuditEvent::getAction).contains("AUTH_LOGIN_FAILED", "AUTH_RATE_LIMITED");
        assertThat(events).filteredOn(e -> "AUTH_LOGIN_FAILED".equals(e.getAction()))
            .anyMatch(e -> "partner.admin".equals(e.getActorUsername()) && e.getIpHash() != null);
    }

    @Test
    void successfulLoginResetsUserIpFailureCounter() throws Exception {
        // 4 failed attempts (one below userIpCapacity=5)
        for (int i = 0; i < userIpCapacity - 1; i++) {
            mockMvc.perform(post("/portal/login").with(csrf())
                    .with(req -> { req.setRemoteAddr("198.51.100.80"); return req; })
                    .param("username", "associate.one")
                    .param("password", "WrongPass!"))
                .andExpect(status().is3xxRedirection());
        }

        // Valid login resets (associate.one, 198.51.100.80) counter back to 0
        mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.80"); return req; })
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"));

        // Can now sustain another (userIpCapacity - 1) failures from same IP before lock
        for (int i = 0; i < userIpCapacity - 1; i++) {
            mockMvc.perform(post("/portal/login").with(csrf())
                    .with(req -> { req.setRemoteAddr("198.51.100.80"); return req; })
                    .param("username", "associate.one")
                    .param("password", "WrongAgain!"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/portal/login?error"));
        }
    }

    @Test
    void mfaEnrollmentIssuesTenHashedRecoveryCodesShownExactlyOnce() throws Exception {
        MvcResult loginRes = mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.81"); return req; })
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"))
            .andReturn();
        MockHttpSession session = (MockHttpSession) loginRes.getRequest().getSession(false);

        mockMvc.perform(get("/portal/mfa").session(session))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("mfaEnrollmentSecret")));

        User enrolled = userRepository.findByUsernameIgnoreCase("associate.one").orElseThrow();
        String totpCode = totpMfaService.generateCurrentCode(enrolled.getTotpSecret(), Instant.now().getEpochSecond());

        mockMvc.perform(post("/portal/mfa").session(session).with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.81"); return req; })
                .param("code", totpCode))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa/recovery"));

        // Shown once on first GET; cleared on reload
        MvcResult firstRecoveryGet = mockMvc.perform(get("/portal/mfa/recovery").session(session))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("mfaRecoveryCodesList")))
            .andReturn();
        List<String> displayedCodes = extractRecoveryCodes(firstRecoveryGet.getResponse().getContentAsString());
        assertThat(displayedCodes).hasSize(10);

        mockMvc.perform(get("/portal/mfa/recovery").session(session))
            .andExpect(status().isOk())
            .andExpect(content().string(not(containsString("mfaRecoveryCodesList"))))
            .andExpect(content().string(containsString("mfaRecoveryClearedNote")));

        // Persisted recovery codes are salted/peppered hashes, never plaintext
        List<MfaRecoveryCode> rows = recoveryCodeRepository.findByUserIdOrderByIdAsc(enrolled.getId());
        assertThat(rows).hasSize(10);
        for (MfaRecoveryCode row : rows) {
            assertThat(row.getCodeHash()).hasSize(64);
            assertThat(row.getUsedAt()).isNull();
            for (String plain : displayedCodes) {
                assertThat(row.getCodeHash()).doesNotContain(plain.replace("-", "")).doesNotContain(plain);
            }
        }
    }

    @Test
    void recoveryCodeWorksOnceAtMfaChallengeAndFailuresCountTowardMfaLimit() throws Exception {
        List<String> codes = enrollStaffViaApiAndReturnCodes(employeeA, "StaffPass#2026", "198.51.100.82");
        String singleUseCode = codes.get(0);

        // Login -> supply recovery code in place of TOTP -> succeeds once
        MvcResult login1 = mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.83"); return req; })
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"))
            .andReturn();
        MockHttpSession session1 = (MockHttpSession) login1.getRequest().getSession(false);

        mockMvc.perform(post("/portal/mfa").session(session1).with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.83"); return req; })
                .param("code", singleUseCode))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal"));

        mockMvc.perform(get("/api/portal/tasks").session(session1)).andExpect(status().isOk());
        assertThat(auditEventRepository.findAll()).extracting(AuditEvent::getAction)
            .contains("MFA_RECOVERY_CODE_USED");
        assertThat(recoveryCodeRepository.countByUserIdAndUsedAtIsNull(employeeA.getId())).isEqualTo(9);

        // Reusing the SAME recovery code fails and counts toward the MFA failure rate limit (5 -> 429)
        MvcResult login2 = mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.84"); return req; })
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"))
            .andReturn();
        MockHttpSession session2 = (MockHttpSession) login2.getRequest().getSession(false);

        for (int i = 0; i < userIpCapacity; i++) {
            mockMvc.perform(post("/portal/mfa").session(session2).with(csrf())
                    .with(req -> { req.setRemoteAddr("198.51.100.84"); return req; })
                    .param("code", i == 0 ? singleUseCode : "ZZZZZ-ZZZZZ"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/portal/mfa?error"));
        }

        mockMvc.perform(post("/portal/mfa").session(session2).with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.84"); return req; })
                .param("code", codes.get(1)))
            .andExpect(status().isTooManyRequests())
            .andExpect(header().exists("Retry-After"));

        // Different IP still completes MFA cleanly with second recovery code
        MvcResult loginIpB = mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.85"); return req; })
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andReturn();
        MockHttpSession sessionIpB = (MockHttpSession) loginIpB.getRequest().getSession(false);
        mockMvc.perform(post("/portal/mfa").session(sessionIpB).with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.85"); return req; })
                .param("code", codes.get(1)))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal"));
    }

    @Test
    void adminResetMfaForcesReenrollmentRevokesSessionsAndGuardsSelfReset() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.86");
        List<String> empCodes = enrollStaffViaApiAndReturnCodes(employeeA, "StaffPass#2026", "198.51.100.87");
        MockHttpSession empSession = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.88");

        // Non-admin receives 403 on MFA reset endpoint
        mockMvc.perform(post("/api/portal/users/{id}/mfa/reset", adminUser.getId())
                .session(empSession).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isForbidden());

        // Admin resets employeeA MFA -> clears totpSecret, deletes recovery codes, kills employeeA session
        mockMvc.perform(post("/api/portal/users/{id}/mfa/reset", employeeA.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.mfaEnabled").value(false));

        User resetEmp = userRepository.findById(employeeA.getId()).orElseThrow();
        assertThat(resetEmp.isMfaEnabled()).isFalse();
        assertThat(resetEmp.getTotpSecret()).isNull();
        assertThat(recoveryCodeRepository.findByUserIdOrderByIdAsc(employeeA.getId())).isEmpty();
        assertThat(empCodes).isNotEmpty();

        mockMvc.perform(get("/api/portal/tasks").session(empSession)).andExpect(status().isUnauthorized());

        // Next employee login forces mandatory re-enrollment
        MvcResult nextEmpLogin = mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.89"); return req; })
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"))
            .andReturn();
        mockMvc.perform(get("/portal/mfa").session((MockHttpSession) nextEmpLogin.getRequest().getSession(false)))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("mfaEnrollmentSecret")));

        // Admin self-reset rejected without current TOTP or recovery code (403); accepted with valid TOTP code
        MockHttpSession otherAdminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.90");
        mockMvc.perform(post("/api/portal/users/{id}/mfa/reset", adminUser.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentCode\":\"000000\"}"))
            .andExpect(status().isForbidden());

        User freshAdmin = userRepository.findById(adminUser.getId()).orElseThrow();
        String adminTotp = totpMfaService.generateCurrentCode(freshAdmin.getTotpSecret(), Instant.now().getEpochSecond());
        mockMvc.perform(post("/api/portal/users/{id}/mfa/reset", adminUser.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentCode\":\"" + adminTotp + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.mfaEnabled").value(false));

        // Other admin session killed; current admin session directed to re-enroll
        mockMvc.perform(get("/api/portal/tasks").session(otherAdminSession)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/portal").session(adminSession))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"));

        assertThat(auditEventRepository.findAll()).extracting(AuditEvent::getAction)
            .contains("MFA_RESET_REJECTED", "MFA_RESET_BY_ADMIN");
    }

    @Test
    void regenerateRecoveryCodesRequiresValidTotpCodeAndReplacesOldCodes() throws Exception {
        List<String> initialCodes = enrollStaffViaApiAndReturnCodes(employeeA, "StaffPass#2026", "198.51.100.91");
        MockHttpSession session = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.92");

        // Wrong code & using a recovery code are both rejected (TOTP required)
        mockMvc.perform(post("/api/portal/mfa/recovery-codes/regenerate")
                .session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"000000\"}"))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/portal/mfa/recovery-codes/regenerate")
                .session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + initialCodes.get(0) + "\"}"))
            .andExpect(status().isForbidden());

        User enrolled = userRepository.findById(employeeA.getId()).orElseThrow();
        String validTotp = totpMfaService.generateCurrentCode(enrolled.getTotpSecret(), Instant.now().getEpochSecond());

        MvcResult regenRes = mockMvc.perform(post("/api/portal/mfa/recovery-codes/regenerate")
                .session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + validTotp + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.recoveryCodes.length()").value(10))
            .andReturn();

        JsonNode arr = objectMapper.readTree(regenRes.getResponse().getContentAsString()).path("recoveryCodes");
        String freshCode = arr.get(0).asString();
        assertThat(freshCode).isNotIn(initialCodes);

        // Old recovery code invalidated; fresh recovery code accepted
        MvcResult challengeLogin = mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.93"); return req; })
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andReturn();
        MockHttpSession mfaSession = (MockHttpSession) challengeLogin.getRequest().getSession(false);

        mockMvc.perform(post("/portal/mfa").session(mfaSession).with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.93"); return req; })
                .param("code", initialCodes.get(0)))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa?error"));

        mockMvc.perform(post("/portal/mfa").session(mfaSession).with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.93"); return req; })
                .param("code", freshCode))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal"));
    }

    @Test
    void parallelBurstOfFortyWrongPasswordsAllowsAtMostFiveAuthFailuresAndReturns429ForRest() throws Exception {
        int threads = 40;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return mockMvc.perform(post("/portal/login").with(csrf())
                            .with(req -> { req.setRemoteAddr("198.51.100.160"); return req; })
                            .param("username", "associate.one")
                            .param("password", "BurstWrongPass!"))
                        .andReturn().getResponse().getStatus();
                }));
            }
            ready.await();
            start.countDown();

            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get());
            }

            long authReached = statuses.stream().filter(s -> s == 302).count();
            long throttled = statuses.stream().filter(s -> s == 429).count();
            assertThat(authReached).isLessThanOrEqualTo(userIpCapacity);
            assertThat(throttled).isGreaterThanOrEqualTo(threads - userIpCapacity);

            long failedAudits = auditEventRepository.findAll().stream()
                .filter(e -> "AUTH_LOGIN_FAILED".equals(e.getAction())
                    && "associate.one".equals(e.getActorUsername()))
                .count();
            assertThat(failedAudits).isEqualTo(userIpCapacity);
        } finally {
            pool.shutdownNow();
        }

        // Valid login for the same username from a different IP still succeeds
        mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.161"); return req; })
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"));
    }

    @Test
    void successfulLoginAfterTwoFailuresResetsBudgetAndMidRequestExceptionsDoNotLeakReservation() throws Exception {
        // 2 wrong passwords followed by 1 valid login resets (associate.one, 198.51.100.162) to 0
        for (int i = 0; i < 2; i++) {
            mockMvc.perform(post("/portal/login").with(csrf())
                    .with(req -> { req.setRemoteAddr("198.51.100.162"); return req; })
                    .param("username", "associate.one")
                    .param("password", "WrongTwice!"))
                .andExpect(status().is3xxRedirection());
        }
        mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.162"); return req; })
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"));

        // Must have full budget (5 failures) available again before 429
        for (int i = 0; i < userIpCapacity; i++) {
            mockMvc.perform(post("/portal/login").with(csrf())
                    .with(req -> { req.setRemoteAddr("198.51.100.162"); return req; })
                    .param("username", "associate.one")
                    .param("password", "WrongAgain!"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/portal/login?error"));
        }
        mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.162"); return req; })
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andExpect(status().isTooManyRequests());

        // Unit check on AuthRateLimitFilter exception refund safety (no leaked reservation on throw)
        RateLimitService isolated = new RateLimitService(5, 60);
        AuthRateLimitFilter filter = new AuthRateLimitFilter(isolated, auditService, 5, 30, 900, 20, 900, 0);

        MockHttpServletRequest reqAfterSuccessThrow = new MockHttpServletRequest("POST", "/portal/login");
        reqAfterSuccessThrow.setRemoteAddr("198.51.100.163");
        reqAfterSuccessThrow.setParameter("username", "partner.admin");
        try {
            filter.doFilter(reqAfterSuccessThrow, new MockHttpServletResponse(), (req, res) -> {
                req.setAttribute(AuthRateLimitFilter.AUTH_OUTCOME_ATTR, AuthRateLimitFilter.AUTH_OUTCOME_SUCCESS);
                throw new RuntimeException("Simulated mid-request error after auth success");
            });
        } catch (RuntimeException ignored) {
            // Expected
        }
        assertThat(isolated.getCurrentCount(
            RateLimitService.userIpKey("partner.admin", "198.51.100.163"),
            AuthRateLimitFilter.LOGIN_USER_IP_BUCKET, 900)).isZero();
        assertThat(isolated.getCurrentCount("198.51.100.163", AuthRateLimitFilter.LOGIN_IP_BUCKET, 900)).isZero();

        MockHttpServletRequest reqBeforeOutcomeThrow = new MockHttpServletRequest("POST", "/portal/login");
        reqBeforeOutcomeThrow.setRemoteAddr("198.51.100.163");
        reqBeforeOutcomeThrow.setParameter("username", "partner.admin");
        try {
            filter.doFilter(reqBeforeOutcomeThrow, new MockHttpServletResponse(), (req, res) -> {
                throw new RuntimeException("Simulated mid-request crash before auth completed");
            });
        } catch (RuntimeException ignored) {
            // Expected
        }
        assertThat(isolated.getCurrentCount(
            RateLimitService.userIpKey("partner.admin", "198.51.100.163"),
            AuthRateLimitFilter.LOGIN_USER_IP_BUCKET, 900)).isZero();
        assertThat(isolated.getCurrentCount("198.51.100.163", AuthRateLimitFilter.LOGIN_IP_BUCKET, 900)).isZero();
    }

    @Test
    void distributedGuessingAcrossTwentyFiveIpsTriggersOneAlertAndProgressiveDelayWithoutLockingAdmin()
            throws Exception {
        String adminTotpSecret = totpMfaService.generateSecret();
        adminUser.setTotpSecret(adminTotpSecret);
        adminUser.setMfaEnabled(true);
        userRepository.save(adminUser);

        long lastElapsedMs = 0L;
        int attempts = usernameGlobalCapacity + 5; // 25 failures from 25 distinct IPs
        for (int i = 1; i <= attempts; i++) {
            final String ip = "198.51.101." + i;
            long startedNs = System.nanoTime();
            mockMvc.perform(post("/portal/login").with(csrf())
                    .with(req -> { req.setRemoteAddr(ip); return req; })
                    .param("username", "partner.admin")
                    .param("password", "DistributedWrong#" + i))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/portal/login?error"));
            lastElapsedMs = (System.nanoTime() - startedNs) / 1_000_000L;
        }

        // Later attempts experience progressive delay (<= 3s), while alert + outbox fire strictly ONCE per window
        assertThat(lastElapsedMs).isGreaterThanOrEqualTo(400L).isLessThanOrEqualTo(3900L);

        List<AuditEvent> distributedAlerts = auditEventRepository.findAll().stream()
            .filter(e -> "AUTH_DISTRIBUTED_GUESSING_SUSPECTED".equals(e.getAction())
                && "partner.admin".equals(e.getActorUsername()))
            .toList();
        assertThat(distributedAlerts).hasSize(1);

        List<NotificationOutbox> securityAlerts = outboxRepository.findAll().stream()
            .filter(o -> "SECURITY_ALERT".equals(o.getReferenceType()))
            .toList();
        assertThat(securityAlerts).hasSize(1);
        assertThat(securityAlerts.get(0).getSubject()).isEqualTo("Repeated failed sign-ins for partner.admin");
        assertThat(securityAlerts.get(0).getPayload())
            .doesNotContain("DistributedWrong")
            .doesNotContain("AdminPass#2026")
            .doesNotContain("198.51.101.");

        // Legitimate admin sign-in with correct password + TOTP MFA from a new IP STILL succeeds
        MvcResult adminLogin = mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.101.99"); return req; })
                .param("username", "partner.admin")
                .param("password", "AdminPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"))
            .andReturn();
        MockHttpSession adminSession = (MockHttpSession) adminLogin.getRequest().getSession(false);

        String code = totpMfaService.generateCurrentCode(adminTotpSecret, Instant.now().getEpochSecond());
        mockMvc.perform(post("/portal/mfa").session(adminSession).with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.101.99"); return req; })
                .param("code", code))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal"));

        mockMvc.perform(get("/api/portal/tasks").session(adminSession)).andExpect(status().isOk());
    }

    private List<String> enrollStaffViaApiAndReturnCodes(User user, String password, String ip) throws Exception {
        MvcResult loginRes = mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr(ip); return req; })
                .param("username", user.getUsername())
                .param("password", password))
            .andExpect(status().is3xxRedirection())
            .andReturn();
        MockHttpSession session = (MockHttpSession) loginRes.getRequest().getSession(false);

        MvcResult enrollRes = mockMvc.perform(post("/api/portal/mfa/enroll")
                .session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isOk()).andReturn();
        String secret = objectMapper.readTree(enrollRes.getResponse().getContentAsString()).path("secret").asString();
        String code = totpMfaService.generateCurrentCode(secret, Instant.now().getEpochSecond());

        MvcResult confirmRes = mockMvc.perform(post("/api/portal/mfa/confirm")
                .session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.recoveryCodes.length()").value(10))
            .andReturn();

        JsonNode codesNode = objectMapper.readTree(confirmRes.getResponse().getContentAsString()).path("recoveryCodes");
        List<String> list = new ArrayList<>();
        codesNode.forEach(node -> list.add(node.asString()));
        return list;
    }

    private static List<String> extractRecoveryCodes(String html) {
        List<String> codes = new ArrayList<>();
        Matcher matcher = RECOVERY_CODE_HTML_PATTERN.matcher(html);
        while (matcher.find()) {
            codes.add(matcher.group(1));
        }
        return codes;
    }
}
