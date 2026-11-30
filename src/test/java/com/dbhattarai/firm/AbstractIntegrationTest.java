package com.dbhattarai.firm;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import com.dbhattarai.firm.security.RateLimitService;
import com.dbhattarai.firm.security.TotpMfaService;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

/**
 * Base integration test wiring a shared EmbeddedPostgreSQL instance with Flyway and Hibernate ddl-auto=validate.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
public abstract class AbstractIntegrationTest {

    private static final EmbeddedPostgres POSTGRES = startPostgres();

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    protected RateLimitService rateLimitService;

    @Autowired
    protected TotpMfaService totpMfaService;

    @Autowired
    protected UserRepository baseUserRepository;

    @BeforeEach
    void resetSecurityState() {
        rateLimitService.clearBuckets();
    }

    /**
     * Authenticates a staff or portal user through password login and RFC 6238 TOTP verification,
     * returning the verified HTTP session for subsequent MockMvc calls.
     */
    protected MockHttpSession authenticateWithMfa(User user, String rawPassword, String remoteIp) throws Exception {
        User persisted = user.getId() != null
            ? baseUserRepository.findById(user.getId()).orElse(user)
            : user;
        if (!persisted.isMfaEnabled() || persisted.getTotpSecret() == null || persisted.getTotpSecret().isBlank()) {
            persisted.setTotpSecret(totpMfaService.generateSecret());
            persisted.setMfaEnabled(true);
            persisted = baseUserRepository.save(persisted);
        }

        MvcResult loginResult = mockMvc.perform(post("/portal/login")
                .with(csrf())
                .with(req -> {
                    req.setRemoteAddr(remoteIp);
                    return req;
                })
                .param("username", persisted.getUsername())
                .param("password", rawPassword))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal/mfa"))
            .andReturn();

        MockHttpSession session = (MockHttpSession) loginResult.getRequest().getSession(false);
        String validCode = totpMfaService.generateCurrentCode(
            persisted.getTotpSecret(),
            Instant.now().getEpochSecond()
        );

        mockMvc.perform(post("/portal/mfa")
                .session(session)
                .with(csrf())
                .with(req -> {
                    req.setRemoteAddr(remoteIp);
                    return req;
                })
                .param("code", validCode))
            .andExpect(status().is3xxRedirection())
            .andExpect(redirectedUrl("/portal"));

        return session;
    }

    private static EmbeddedPostgres startPostgres() {
        try {
            EmbeddedPostgres pg = EmbeddedPostgres.builder().start();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    pg.close();
                } catch (IOException ignored) {
                    // Best-effort cleanup on JVM exit
                }
            }));
            return pg;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to start EmbeddedPostgres for integration tests", ex);
        }
    }

    @DynamicPropertySource
    static void registerDatasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl("postgres", "postgres"));
        registry.add("spring.datasource.username", () -> "postgres");
        registry.add("spring.datasource.password", () -> "postgres");
    }
}
