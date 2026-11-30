package com.dbhattarai.firm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dbhattarai.firm.publicsite.entity.Consultation;
import com.dbhattarai.firm.publicsite.entity.QuickCallback;
import com.dbhattarai.firm.publicsite.repository.ConsultationRepository;
import com.dbhattarai.firm.publicsite.repository.QuickCallbackRepository;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * Integration tests for consultation booking, quick callbacks, XSS/phone validation, and PostgreSQL persistence.
 */
class ConsultationApiTest extends AbstractIntegrationTest {

    @Autowired
    private ConsultationRepository consultationRepository;

    @Autowired
    private QuickCallbackRepository quickCallbackRepository;

    @BeforeEach
    void cleanConsultations() {
        consultationRepository.deleteAll();
        quickCallbackRepository.deleteAll();
    }

    @Test
    void practiceAreasMatchesExpressContract() throws Exception {
        mockMvc.perform(get("/api/consultations/practice-areas"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.practiceAreas.length()").value(6))
            .andExpect(jsonPath("$.practiceAreas[0].id").value("income_tax"))
            .andExpect(jsonPath("$.practiceAreas[1].id").value("gst"))
            .andExpect(jsonPath("$.officeHubs.length()").value(3))
            .andExpect(jsonPath("$.officeHubs[0].id").value("guwahati"));
    }

    @Test
    void bookConsultationPersistsToPostgresGeneratesWhatsAppAndSupportsLabels() throws Exception {
        String payload = objectMapper.writeValueAsString(Map.of(
            "clientName", "Assam Infra Pvt Ltd",
            "clientPhone", "+91 98765 43210",
            "practiceArea", "GST Filing & Audit",
            "office", "Guwahati Office (Assam)",
            "mode", "In-Person at Office",
            "notes", "Sec 73 GST notice for FY 2022-23"
        ));

        MvcResult result = mockMvc.perform(post("/api/consultations/book")
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.booking.bookingId").isNotEmpty())
            .andExpect(jsonPath("$.booking.whatsappUrl").isNotEmpty())
            .andReturn();

        JsonNode booking = objectMapper.readTree(result.getResponse().getContentAsString()).path("booking");
        String bookingId = booking.path("bookingId").asString();
        String whatsappUrl = booking.path("whatsappUrl").asString();

        assertThat(bookingId).matches("^DBC-\\d{4}-\\d{4}$");
        assertThat(whatsappUrl).startsWith("https://wa.me/918798478199?text=");

        List<Consultation> saved = consultationRepository.findAll();
        assertThat(saved).hasSize(1);
        assertThat(saved.getFirst().getBookingId()).isEqualTo(bookingId);
        assertThat(saved.getFirst().getClientName()).isEqualTo("Assam Infra Pvt Ltd");
        assertThat(saved.getFirst().getWhatsappUrl()).isEqualTo(whatsappUrl);

        // Verify AES-256-GCM PII encryption at rest in PostgreSQL
        Map<String, Object> rawRow = jdbcTemplate.queryForMap(
            "SELECT client_name, client_phone, notes, whatsapp_url, phone_hmac FROM consultations WHERE booking_id = ?",
            bookingId);
        assertThat((String) rawRow.get("client_name")).startsWith("v1:").doesNotContain("Assam Infra");
        assertThat((String) rawRow.get("client_phone")).startsWith("v1:").doesNotContain("98765");
        assertThat((String) rawRow.get("notes")).startsWith("v1:").doesNotContain("Sec 73");
        assertThat((String) rawRow.get("whatsapp_url")).startsWith("v1:").doesNotContain("Assam Infra");
        assertThat((String) rawRow.get("phone_hmac")).hasSize(64);

        // Verify transactional notification outbox entry was queued in encrypted form
        Map<String, Object> outboxRow = jdbcTemplate.queryForMap(
            "SELECT channel, status, recipient, payload FROM notification_outbox WHERE reference_id = ?",
            bookingId);
        assertThat(outboxRow.get("channel")).isEqualTo("WHATSAPP");
        assertThat(outboxRow.get("status")).isEqualTo("PENDING");
        assertThat((String) outboxRow.get("recipient")).startsWith("v1:");
        assertThat((String) outboxRow.get("payload")).startsWith("v1:");
    }

    @Test
    void bookConsultationStripsXssAndRejectsFakePhonesAndUnlistedValues() throws Exception {
        String xssPayload = objectMapper.writeValueAsString(Map.of(
            "clientName", "<script>alert(1)</script>Rohan\u0000",
            "clientPhone", "+91 9876543210",
            "practiceArea", "gst",
            "office", "guwahati",
            "mode", "in_person",
            "notes", "<img src=x onerror=alert(1)>Need ITR help"
        ));

        MvcResult xssResult = mockMvc.perform(post("/api/consultations/book")
                .with(req -> { req.setRemoteAddr("198.51.100.10"); return req; })
                .contentType(MediaType.APPLICATION_JSON)
                .content(xssPayload))
            .andExpect(status().isCreated())
            .andReturn();

        JsonNode xssBooking = objectMapper.readTree(xssResult.getResponse().getContentAsString()).path("booking");
        assertThat(xssBooking.path("clientName").asString()).doesNotContain("<", ">", "\u0000");
        assertThat(xssBooking.path("notes").asString()).doesNotContain("<", ">");
        assertThat(consultationRepository.findAll().getFirst().getClientName()).doesNotContain("<", ">", "\u0000");

        int ipOffset = 20;
        for (String badPhone : List.of("--------", "aaaaaaaa", "+()- ()-", "        ", "12345")) {
            final int ipOctet = ipOffset++;
            String invalidPhonePayload = objectMapper.writeValueAsString(Map.of(
                "clientName", "Valid Client",
                "clientPhone", badPhone
            ));
            mockMvc.perform(post("/api/consultations/book")
                    .with(req -> { req.setRemoteAddr("198.51.100." + ipOctet); return req; })
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(invalidPhonePayload))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false));
        }

        String unlistedPayload = objectMapper.writeValueAsString(Map.of(
            "clientName", "Test Entity",
            "clientPhone", "9876543210",
            "practiceArea", "INJECTED_ARBITRARY_AREA",
            "office", "FAKE_OFFICE",
            "mode", "TELEPATHY"
        ));
        mockMvc.perform(post("/api/consultations/book")
                .with(req -> { req.setRemoteAddr("198.51.100.30"); return req; })
                .contentType(MediaType.APPLICATION_JSON)
                .content(unlistedPayload))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.success").value(false));

        // Malformed JSON and oversized (>64KB) payload checks
        mockMvc.perform(post("/api/consultations/book")
                .with(req -> { req.setRemoteAddr("198.51.100.31"); return req; })
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"clientName\": \"Broken"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false));

        String bigNotes = "A".repeat(70 * 1024);
        String oversizedPayload = objectMapper.writeValueAsString(Map.of(
            "clientName", "Oversized Client",
            "clientPhone", "9876543210",
            "notes", bigNotes
        ));
        mockMvc.perform(post("/api/consultations/book")
                .with(req -> { req.setRemoteAddr("198.51.100.32"); return req; })
                .contentType(MediaType.APPLICATION_JSON)
                .content(oversizedPayload))
            .andExpect(status().isContentTooLarge())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void quickCallbackParsesStringFalseSafelyAndGeneratesUniqueBurstIds() throws Exception {
        String stringFalsePayload = objectMapper.writeValueAsString(Map.of(
            "name", "Priority Bug Check",
            "phone", "9876543210",
            "topic", "Income Tax",
            "isPriority", "false"
        ));

        MvcResult falseResult = mockMvc.perform(post("/api/consultations/quick-callback")
                .with(req -> { req.setRemoteAddr("198.51.100.40"); return req; })
                .contentType(MediaType.APPLICATION_JSON)
                .content(stringFalsePayload))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.callback.isPriority").value(false))
            .andExpect(jsonPath("$.callback.status").value("queued"))
            .andReturn();

        String savedId = objectMapper.readTree(falseResult.getResponse().getContentAsString())
            .path("callback").path("id").asString();
        QuickCallback persisted = quickCallbackRepository.findById(savedId).orElseThrow();
        assertThat(persisted.isPriority()).isFalse();

        Map<String, Object> rawCb = jdbcTemplate.queryForMap(
            "SELECT name, phone, phone_hmac FROM quick_callbacks WHERE id = ?", savedId);
        assertThat((String) rawCb.get("name")).startsWith("v1:").doesNotContain("Priority Bug");
        assertThat((String) rawCb.get("phone")).startsWith("v1:").doesNotContain("98765");
        assertThat((String) rawCb.get("phone_hmac")).hasSize(64);

        // Concurrent burst of 15 quick callbacks from distinct IPs must generate 15 distinct IDs
        int burstSize = 15;
        ExecutorService pool = Executors.newFixedThreadPool(5);
        try {
            List<Callable<String>> tasks = new ArrayList<>(burstSize);
            for (int i = 0; i < burstSize; i++) {
                final int idx = i;
                tasks.add(() -> {
                    String burstPayload = objectMapper.writeValueAsString(Map.of(
                        "name", "Burst Client " + idx,
                        "phone", "9876543210",
                        "topic", "GST"
                    ));
                    MvcResult res = mockMvc.perform(post("/api/consultations/quick-callback")
                            .with(req -> { req.setRemoteAddr("203.0.113." + (idx + 1)); return req; })
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(burstPayload))
                        .andExpect(status().isCreated())
                        .andReturn();
                    return objectMapper.readTree(res.getResponse().getContentAsString())
                        .path("callback").path("id").asString();
                });
            }

            List<Future<String>> futures = pool.invokeAll(tasks);
            Set<String> uniqueIds = new HashSet<>();
            for (Future<String> f : futures) {
                uniqueIds.add(f.get());
            }
            assertThat(uniqueIds).hasSize(burstSize);
            assertThat(quickCallbackRepository.count()).isEqualTo(1L + burstSize);
        } finally {
            pool.shutdown();
        }
    }

    @Test
    void rateLimitingBlocksSixthPublicPostFromSameIpWith429() throws Exception {
        String payload = objectMapper.writeValueAsString(Map.of(
            "name", "Rate Limit Tester",
            "phone", "9876543210",
            "topic", "GST"
        ));

        for (int attempt = 1; attempt <= 5; attempt++) {
            mockMvc.perform(post("/api/consultations/quick-callback")
                    .with(req -> { req.setRemoteAddr("203.0.113.200"); return req; })
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(payload))
                .andExpect(status().isCreated());
        }

        mockMvc.perform(post("/api/consultations/quick-callback")
                .with(req -> { req.setRemoteAddr("203.0.113.200"); return req; })
                .contentType(MediaType.APPLICATION_JSON)
                .content(payload))
            .andExpect(status().isTooManyRequests())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false));
    }
}
