package com.dbhattarai.firm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dbhattarai.firm.portal.User;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MvcResult;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import tools.jackson.databind.JsonNode;

/**
 * Completes coverage for all edge cases from the legacy 39-case audit report:
 * path traversal, malformed percent-encoding, unknown API 404 JSON, X-Powered-By removal,
 * exact due day under TZ=UTC, missing/type-confused request bodies, JS prototype office keys,
 * and Thymeleaf XSS escaping.
 */
class EdgeCaseParitySuiteTest extends AbstractIntegrationTest {

    @Autowired
    private TemplateEngine templateEngine;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    void suite1GatewayHardeningTraversalFirewallUnknownApiAndHeaders() throws Exception {
        // 1.4 Path traversal / blocked internal paths never return sensitive files (200)
        for (String traversalPath : List.of(
                "/assets/../../pom.xml",
                "/assets/%2e%2e/application.yml",
                "/services/compliance-service")) {
            int status = mockMvc.perform(get(traversalPath)).andReturn().getResponse().getStatus();
            assertThat(status).isIn(302, 400, 401, 404);
        }

        // 1.7 Malformed percent-encoded URL handled safely without stack trace leakage
        MvcResult malformedUrlResult = mockMvc.perform(get("/api/offices/%E0%A4%A")).andReturn();
        int malformedStatus = malformedUrlResult.getResponse().getStatus();
        assertThat(malformedStatus).isIn(400, 404);
        assertThat(malformedUrlResult.getResponse().getContentAsString())
                .doesNotContain("URIError", "Exception", "at com.", "node_modules");

        // 1.8 Unknown API route returns structured JSON (401 unauthenticated / 404 authenticated with MFA)
        User edgeUser = baseUserRepository.findByUsernameIgnoreCase("edge.emp")
                .orElseGet(() -> baseUserRepository.save(new User(
                        "edge.emp",
                        passwordEncoder.encode("EdgePass#2026"),
                        "Edge Tester",
                        "ROLE_EMPLOYEE")));
        MockHttpSession edgeSession = authenticateWithMfa(edgeUser, "EdgePass#2026", "198.51.100.51");
        mockMvc.perform(get("/api/nonexistent-endpoint").session(edgeSession))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false));

        // 1.9 X-Powered-By header is never leaked
        mockMvc.perform(get("/health"))
                .andExpect(status().isOk())
                .andExpect(header().doesNotExist("X-Powered-By"));
    }

    @Test
    void suite2ComplianceExactDueDayAndTimezoneParity() throws Exception {
        TimeZone prev = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            // 2.1 Exact due day 2026-11-20 => GSTR-3B daysLeft: 0, critical, Due Today!
            MvcResult res = mockMvc.perform(get("/api/compliance/deadlines")
                            .param("refDate", "2026-11-20T06:00:00Z"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andReturn();

            JsonNode root = objectMapper.readTree(res.getResponse().getContentAsString());
            JsonNode gstr3b = null;
            for (JsonNode item : root.path("deadlines")) {
                if ("gstr-3b".equals(item.path("id").asString())) {
                    gstr3b = item;
                }
            }
            assertThat(gstr3b).isNotNull();
            assertThat(gstr3b.path("urgency").path("daysLeft").asLong()).isZero();
            assertThat(gstr3b.path("urgency").path("category").asString()).isEqualTo("critical");
            assertThat(gstr3b.path("urgency").path("daysLeftText").asString()).isEqualTo("Due Today!");
        } finally {
            TimeZone.setDefault(prev);
        }
    }

    @Test
    void suite3ConsultationMissingBodyAndTypeConfusionReturn400Json() throws Exception {
        // 3.3 Missing JSON body / Content-Type: text/plain returns structured 400 JSON (no 500)
        mockMvc.perform(post("/api/consultations/book")
                        .with(req -> { req.setRemoteAddr("198.51.100.71"); return req; })
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("plain text body"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false));

        mockMvc.perform(post("/api/consultations/book")
                        .with(req -> { req.setRemoteAddr("198.51.100.72"); return req; })
                        .contentType(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false));

        // 3.4 Type confusion ({$ne: ""} / array phone) rejected cleanly with 400 JSON
        mockMvc.perform(post("/api/consultations/book")
                        .with(req -> { req.setRemoteAddr("198.51.100.73"); return req; })
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"clientName\":{\"$ne\":\"\"},\"clientPhone\":[\"9876543210\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void suite4OfficesPrototypeKeysReturn404JsonNever500() throws Exception {
        // 4.2 Prototype keys constructor, toString, __proto__ must return 404 JSON
        for (String key : List.of("constructor", "toString", "__proto__")) {
            mockMvc.perform(get("/api/offices/{id}", key))
                    .andExpect(status().isNotFound())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$.success").value(false));
        }
    }

    @Test
    void suite5ThymeleafEscapesDynamicTitleAndHandlesEmptyGracefully() {
        Context malicious = new Context();
        malicious.setVariable("title", "<script>alert('xss')</script>");
        malicious.setVariable("cspNonce", "testnonce");
        String rendered = templateEngine.process("index", malicious);
        assertThat(rendered)
                .contains("&lt;script&gt;alert(&#39;xss&#39;)&lt;/script&gt;")
                .doesNotContain("<title><script>");

        Context empty = new Context();
        empty.setVariable("cspNonce", "testnonce");
        String defaultRendered = templateEngine.process("index", empty);
        assertThat(new String(defaultRendered.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8))
                .contains("D Bhattarai &amp; Co | Chartered Accountants (Guwahati &amp; Naharlagun)");
    }
}
