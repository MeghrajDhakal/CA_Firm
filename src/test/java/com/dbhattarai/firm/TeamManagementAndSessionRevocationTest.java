package com.dbhattarai.firm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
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
import com.dbhattarai.firm.practice.VaultDocumentRepository;
import com.dbhattarai.firm.security.AuditEvent;
import com.dbhattarai.firm.security.AuditEventRepository;
import com.dbhattarai.firm.security.MfaRecoveryCodeRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * Focused integration tests for team provisioning, temporary password expiration and rotation,
 * account disablement revocation, and cross-session invalidation on password/credential changes.
 */
class TeamManagementAndSessionRevocationTest extends AbstractIntegrationTest {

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
    @Autowired private PasswordEncoder passwordEncoder;

    private User adminUser;
    private User employeeA;
    private User employeeB;

    @BeforeEach
    void seedTeamData() {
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
        clientRepository.save(new Client(
            "Brahmaputra Tea Estates Pvt Ltd", "AABCB1234F", "18AABCB1234F1Z5",
            "+91 98640 11223", "accounts@brahmaputratea.in", "guwahati"));
    }

    @Test
    void nonAdminBlockedFromTeamEndpointsAndRosterOmitsSecrets() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.31");
        MockHttpSession empSession = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.32");

        mockMvc.perform(get("/api/portal/users").session(empSession)).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/portal/users")
                .session(empSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"rogue.u\",\"fullName\":\"R\",\"role\":\"EMPLOYEE\",\"password\":\"ValidPass#2026\"}"))
            .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/portal/users/{id}/enabled", employeeB.getId())
                .session(empSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}"))
            .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/portal/users/{id}/password", employeeB.getId())
                .session(empSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"newPassword\":\"ResetPass#2026\"}"))
            .andExpect(status().isForbidden());

        MvcResult listRes = mockMvc.perform(get("/api/portal/users").session(adminSession))
            .andExpect(status().isOk()).andReturn();
        String json = listRes.getResponse().getContentAsString();
        assertThat(json)
            .doesNotContain("totpSecret")
            .doesNotContain("passwordHash")
            .doesNotContain("$argon2id$");
        JsonNode arr = objectMapper.readTree(json);
        assertThat(arr).hasSize(3);
    }

    @Test
    void duplicateUsernameShortPasswordAndAdminSelfDisableRejected() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.33");

        mockMvc.perform(post("/api/portal/users")
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "username", "ASSOCIATE.ONE", "fullName", "Dup",
                    "role", "EMPLOYEE", "password", "LongValidPass#2026"))))
            .andExpect(status().isConflict());

        mockMvc.perform(post("/api/portal/users")
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "username", "short.user", "fullName", "Short",
                    "role", "EMPLOYEE", "password", "short"))))
            .andExpect(status().isBadRequest());

        mockMvc.perform(patch("/api/portal/users/{id}/enabled", adminUser.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}"))
            .andExpect(status().isBadRequest());
    }

    @Test
    void disablingUserImmediatelyRevokesActiveApiAndPageSessions() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.34");
        MockHttpSession empApiSession = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.35");
        MockHttpSession empPageSession = authenticateWithMfa(employeeB, "StaffPass#2026", "198.51.100.36");

        mockMvc.perform(patch("/api/portal/users/{id}/enabled", employeeA.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.enabled").value(false));

        mockMvc.perform(get("/api/portal/tasks").session(empApiSession))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.success").value(false));

        mockMvc.perform(patch("/api/portal/users/{id}/enabled", employeeB.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\":false}"))
            .andExpect(status().isOk());

        mockMvc.perform(get("/portal").session(empPageSession))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/login?disabled"));

        mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.37"); return req; })
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/login?error"));

        assertThat(auditEventRepository.findAll()).extracting(AuditEvent::getAction)
            .contains("USER_DISABLED");
    }

    @Test
    void newEmployeeMustChangeTempPasswordBeforeMfaEnrollment() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.38");

        mockMvc.perform(post("/api/portal/users")
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "username", "associate.new", "fullName", "Neha Sarma",
                    "role", "EMPLOYEE", "password", "TempPass#2026"))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.mustChangePassword").value(true))
            .andExpect(jsonPath("$.tempPasswordExpiresAt").isNotEmpty())
            .andExpect(jsonPath("$.mfaEnabled").value(false));

        MvcResult loginRes = mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.39"); return req; })
                .param("username", "associate.new")
                .param("password", "TempPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/change-password"))
            .andReturn();
        MockHttpSession newSession = (MockHttpSession) loginRes.getRequest().getSession(false);

        // Cannot access portal, MFA enrollment, or tasks before replacing temporary password
        mockMvc.perform(get("/portal").session(newSession))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/change-password"));
        mockMvc.perform(get("/portal/mfa").session(newSession))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/change-password"));
        mockMvc.perform(post("/api/portal/mfa/enroll").session(newSession).with(csrf()))
            .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/portal/tasks").session(newSession))
            .andExpect(status().isForbidden());

        // Reuse of temporary password rejected cleanly
        mockMvc.perform(post("/api/portal/me/password")
                .session(newSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "currentPassword", "TempPass#2026", "newPassword", "TempPass#2026"))))
            .andExpect(status().isBadRequest());

        // Set new password -> immediately forced through MFA enrollment
        mockMvc.perform(post("/portal/change-password").session(newSession).with(csrf())
                .param("currentPassword", "TempPass#2026")
                .param("newPassword", "PersonalPass#2026")
                .param("confirmPassword", "PersonalPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"));

        mockMvc.perform(get("/portal").session(newSession))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"));

        mockMvc.perform(get("/portal/mfa").session(newSession))
            .andExpect(status().isOk())
            .andExpect(content().string(containsString("mfaEnrollmentSecret")));

        User created = userRepository.findByUsernameIgnoreCase("associate.new").orElseThrow();
        String code = totpMfaService.generateCurrentCode(created.getTotpSecret(), Instant.now().getEpochSecond());
        mockMvc.perform(post("/portal/mfa").session(newSession).with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.39"); return req; })
                .param("code", code))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa/recovery"));

        mockMvc.perform(get("/api/portal/tasks").session(newSession)).andExpect(status().isOk());

        assertThat(auditEventRepository.findAll()).extracting(AuditEvent::getAction)
            .contains("USER_CREATED", "OWN_PASSWORD_CHANGED");
    }

    @Test
    void expiredTemporaryPasswordRejectedAtLoginUntilAdminResets() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.40");

        mockMvc.perform(post("/api/portal/users")
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "username", "associate.exp", "fullName", "Expired User",
                    "role", "EMPLOYEE", "password", "ExpiredTemp#2026"))))
            .andExpect(status().isCreated());

        User user = userRepository.findByUsernameIgnoreCase("associate.exp").orElseThrow();
        user.setTempPasswordExpiresAt(Instant.now().minusSeconds(60));
        userRepository.save(user);

        mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.41"); return req; })
                .param("username", "associate.exp")
                .param("password", "ExpiredTemp#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/login?expired"));

        // Admin resets temporary password -> new 24h window allows login to change-password
        mockMvc.perform(post("/api/portal/users/{id}/password", user.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"newPassword\":\"FreshTempPass#2026\"}"))
            .andExpect(status().isOk());

        mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.42"); return req; })
                .param("username", "associate.exp")
                .param("password", "FreshTempPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/change-password"));
    }

    @Test
    void ownPasswordChangeAndAdminResetInvalidateOtherSessions() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.43");
        MockHttpSession sessionOne = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.44");
        MockHttpSession sessionTwo = authenticateWithMfa(employeeA, "StaffPass#2026", "198.51.100.45");

        // Changing password on sessionOne keeps sessionOne signed in but invalidates sessionTwo
        mockMvc.perform(post("/api/portal/me/password")
                .session(sessionOne).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "currentPassword", "StaffPass#2026", "newPassword", "RotatedOwnPass#2026"))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true));

        mockMvc.perform(get("/api/portal/tasks").session(sessionOne)).andExpect(status().isOk());
        mockMvc.perform(get("/api/portal/tasks").session(sessionTwo)).andExpect(status().isUnauthorized());

        // Fresh login creates sessionThree; admin password reset invalidates BOTH sessionOne and sessionThree
        MockHttpSession sessionThree = authenticateWithMfa(employeeA, "RotatedOwnPass#2026", "198.51.100.46");
        mockMvc.perform(post("/api/portal/users/{id}/password", employeeA.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"newPassword\":\"AdminForcedTemp#2026\"}"))
            .andExpect(status().isOk());

        mockMvc.perform(get("/api/portal/tasks").session(sessionOne)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/portal").session(sessionThree))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/login?revoked"));

        List<AuditEvent> events = auditEventRepository.findAll();
        assertThat(events).extracting(AuditEvent::getAction)
            .contains("OWN_PASSWORD_CHANGED", "USER_PASSWORD_RESET");
    }

    @Test
    void enrolledUserWithAdminResetTempPasswordMustVerifyMfaOrRecoveryBeforeChangingPassword() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.47");

        // Enroll employeeA via portal API and capture single-use recovery codes
        MvcResult firstLogin = mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.48"); return req; })
                .param("username", "associate.one")
                .param("password", "StaffPass#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"))
            .andReturn();
        MockHttpSession enrollSession = (MockHttpSession) firstLogin.getRequest().getSession(false);

        MvcResult enrollRes = mockMvc.perform(post("/api/portal/mfa/enroll")
                .session(enrollSession).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isOk()).andReturn();
        String secret = objectMapper.readTree(enrollRes.getResponse().getContentAsString()).path("secret").asString();
        String confirmCode = totpMfaService.generateCurrentCode(secret, Instant.now().getEpochSecond());

        MvcResult confirmRes = mockMvc.perform(post("/api/portal/mfa/confirm")
                .session(enrollSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + confirmCode + "\"}"))
            .andExpect(status().isOk()).andReturn();
        String recoveryCode = objectMapper.readTree(confirmRes.getResponse().getContentAsString())
            .path("recoveryCodes").get(0).asString();

        // Admin issues temporary password for this already-enrolled user
        mockMvc.perform(post("/api/portal/users/{id}/password", employeeA.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"newPassword\":\"ResetTempOne#2026\"}"))
            .andExpect(status().isOk());

        // Step A: Login with temp password MUST redirect to /portal/mfa FIRST, blocking password change until verified
        MvcResult loginWithTemp = mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.49"); return req; })
                .param("username", "associate.one")
                .param("password", "ResetTempOne#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"))
            .andReturn();
        MockHttpSession resetSession = (MockHttpSession) loginWithTemp.getRequest().getSession(false);

        mockMvc.perform(get("/portal/change-password").session(resetSession))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"));
        mockMvc.perform(post("/api/portal/me/password")
                .session(resetSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"ResetTempOne#2026\",\"newPassword\":\"PersonalAfterMfa#1\"}"))
            .andExpect(status().isForbidden());

        // Verify TOTP -> redirected to /portal/change-password; portal tasks remain blocked until rotated
        String challengeCode = totpMfaService.generateCurrentCode(secret, Instant.now().getEpochSecond());
        mockMvc.perform(post("/portal/mfa").session(resetSession).with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.49"); return req; })
                .param("code", challengeCode))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/change-password"));

        mockMvc.perform(get("/portal").session(resetSession))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/change-password"));
        mockMvc.perform(get("/api/portal/tasks").session(resetSession)).andExpect(status().isForbidden());

        // Change password -> released directly to /portal
        mockMvc.perform(post("/portal/change-password").session(resetSession).with(csrf())
                .param("currentPassword", "ResetTempOne#2026")
                .param("newPassword", "PersonalAfterMfa#1")
                .param("confirmPassword", "PersonalAfterMfa#1"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal"));
        mockMvc.perform(get("/api/portal/tasks").session(resetSession)).andExpect(status().isOk());

        // Step B: Single-use recovery code also satisfies the MFA-first gate before password change
        mockMvc.perform(post("/api/portal/users/{id}/password", employeeA.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"newPassword\":\"ResetTempTwo#2026\"}"))
            .andExpect(status().isOk());

        MvcResult login2 = mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.50"); return req; })
                .param("username", "associate.one")
                .param("password", "ResetTempTwo#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"))
            .andReturn();
        MockHttpSession session2 = (MockHttpSession) login2.getRequest().getSession(false);

        mockMvc.perform(post("/portal/mfa").session(session2).with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.50"); return req; })
                .param("code", recoveryCode))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/change-password"));

        mockMvc.perform(post("/portal/change-password").session(session2).with(csrf())
                .param("currentPassword", "ResetTempTwo#2026")
                .param("newPassword", "PersonalAfterRec#2")
                .param("confirmPassword", "PersonalAfterRec#2"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal"));
        mockMvc.perform(get("/api/portal/tasks").session(session2)).andExpect(status().isOk());
    }

    @Test
    void neverSignedInAndMfaEnrollmentDeadlineFlaggedWithoutAutoDisabling() throws Exception {
        MockHttpSession adminSession = authenticateWithMfa(adminUser, "AdminPass#2026", "198.51.100.51");

        MvcResult createdRes = mockMvc.perform(post("/api/portal/users")
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of(
                    "username", "associate.unclaimed", "fullName", "Unclaimed Staff",
                    "role", "EMPLOYEE", "password", "UnclaimedTemp#2026"))))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.neverSignedIn").value(true))
            .andExpect(jsonPath("$.enabled").value(true))
            .andReturn();

        JsonNode createdDto = objectMapper.readTree(createdRes.getResponse().getContentAsString());
        assertThat(createdDto.path("mfaEnrollmentExpiresAt").asString())
            .isEqualTo(createdDto.path("tempPasswordExpiresAt").asString());

        // Expire temporary password & enrollment deadline; account MUST remain enabled (flagged only)
        User unclaimed = userRepository.findByUsernameIgnoreCase("associate.unclaimed").orElseThrow();
        Instant past = Instant.now().minusSeconds(120);
        unclaimed.setTempPasswordExpiresAt(past);
        unclaimed.setMfaEnrollmentExpiresAt(past);
        userRepository.save(unclaimed);

        mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.52"); return req; })
                .param("username", "associate.unclaimed")
                .param("password", "UnclaimedTemp#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/login?expired"));

        User afterExpiry = userRepository.findById(unclaimed.getId()).orElseThrow();
        assertThat(afterExpiry.isEnabled()).isTrue();

        // Admin resets temporary password -> signs in -> changes password -> neverSignedIn becomes false
        mockMvc.perform(post("/api/portal/users/{id}/password", unclaimed.getId())
                .session(adminSession).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"newPassword\":\"RenewedTemp#2026\"}"))
            .andExpect(status().isOk());

        MvcResult loginOk = mockMvc.perform(post("/portal/login").with(csrf())
                .with(req -> { req.setRemoteAddr("198.51.100.53"); return req; })
                .param("username", "associate.unclaimed")
                .param("password", "RenewedTemp#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/change-password"))
            .andReturn();
        MockHttpSession sessionOk = (MockHttpSession) loginOk.getRequest().getSession(false);

        mockMvc.perform(post("/portal/change-password").session(sessionOk).with(csrf())
                .param("currentPassword", "RenewedTemp#2026")
                .param("newPassword", "ClaimedPersonal#2026")
                .param("confirmPassword", "ClaimedPersonal#2026"))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"));

        MvcResult usersRes = mockMvc.perform(get("/api/portal/users").session(adminSession))
            .andExpect(status().isOk()).andReturn();
        JsonNode usersArr = objectMapper.readTree(usersRes.getResponse().getContentAsString());
        JsonNode claimedRow = null;
        for (JsonNode row : usersArr) {
            if ("associate.unclaimed".equals(row.path("username").asString())) {
                claimedRow = row;
            }
        }
        assertThat(claimedRow).isNotNull();
        assertThat(claimedRow.path("neverSignedIn").asBoolean()).isFalse();
        assertThat(claimedRow.path("lastLoginAt").isNull()).isFalse();
        assertThat(claimedRow.path("enabled").asBoolean()).isTrue();
    }
}
