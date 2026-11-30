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
}
