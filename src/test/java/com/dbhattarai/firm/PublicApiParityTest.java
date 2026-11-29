package com.dbhattarai.firm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.TimeZone;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;

/**
 * Verifies exact Express API contract parity for /health, /api/compliance/**, and /api/offices/**.
 */
class PublicApiParityTest extends AbstractIntegrationTest {

    @Test
    void healthEndpointMatchesExpressGatewaySchema() throws Exception {
        MvcResult result = mockMvc.perform(get("/health"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.status").value("healthy"))
            .andExpect(jsonPath("$.services.gateway").value("online"))
            .andExpect(jsonPath("$.services.complianceService").value("online"))
            .andExpect(jsonPath("$.services.consultationService").value("online"))
            .andExpect(jsonPath("$.services.officesService").value("online"))
            .andExpect(jsonPath("$.version").value("2.1.0-modern"))
            .andReturn();

        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(root.path("timestamp").asString()).isNotBlank();
        assertThat(Instant.parse(root.path("timestamp").asString())).isNotNull();
    }

    @Test
    void complianceRulesReturnsFourSeededRulesWithDescAndSixMarkers() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/compliance/rules"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.rules.length()").value(4))
            .andExpect(jsonPath("$.rules[0].id").value("gstr-3b"))
            .andExpect(jsonPath("$.rules[0].desc").isNotEmpty())
            .andExpect(jsonPath("$.rules[1].id").value("advance-tax"))
            .andExpect(jsonPath("$.rules[1].tranches.length()").value(4))
            .andExpect(jsonPath("$.rules[2].id").value("tds-challan"))
            .andExpect(jsonPath("$.rules[3].id").value("mca-filing"))
            .andExpect(jsonPath("$.markers.TDS.day").value(7))
            .andExpect(jsonPath("$.markers.GSTR1.day").value(11))
            .andExpect(jsonPath("$.markers.ADV_TAX.day").value(15))
            .andExpect(jsonPath("$.markers.PF_ESI.day").value(15))
            .andExpect(jsonPath("$.markers.GSTR3B.day").value(20))
            .andExpect(jsonPath("$.markers.MCA.days.length()").value(2))
            .andReturn();

        JsonNode root = objectMapper.readTree(result.getResponse().getContentAsString());
        assertThat(root.path("markers").size()).isEqualTo(6);
        for (JsonNode rule : root.path("rules")) {
            assertThat(rule.hasNonNull("desc")).isTrue();
            assertThat(rule.has("description")).isFalse();
        }
    }

    @Test
    void complianceDeadlinesRespectsIstBoundaryUnderUtcDefaultTimezone() throws Exception {
        TimeZone previousDefault = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));

            // 2026-11-19T20:00:00Z == 2026-11-20T01:30:00+05:30 (IST Nov 20 => GSTR-3B Due Today!)
            MvcResult istResult = mockMvc.perform(
                    get("/api/compliance/deadlines").param("refDate", "2026-11-19T20:00:00Z"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andReturn();

            JsonNode gstr3bIst = findRuleById(
                objectMapper.readTree(istResult.getResponse().getContentAsString()), "gstr-3b");
            assertThat(gstr3bIst.path("urgency").path("daysLeft").asLong()).isZero();
            assertThat(gstr3bIst.path("urgency").path("category").asString()).isEqualTo("critical");
            assertThat(gstr3bIst.path("urgency").path("daysLeftText").asString()).isEqualTo("Due Today!");
        } finally {
            TimeZone.setDefault(previousDefault);
        }

        // Day after due (Nov 21 -> Dec 20)
        MvcResult nextMonthResult = mockMvc.perform(
                get("/api/compliance/deadlines").param("refDate", "2026-11-21T06:00:00Z"))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode gstr3bNext = findRuleById(
            objectMapper.readTree(nextMonthResult.getResponse().getContentAsString()), "gstr-3b");
        assertThat(gstr3bNext.path("urgency").path("daysLeft").asLong()).isEqualTo(29L);
        assertThat(gstr3bNext.path("urgency").path("category").asString()).isEqualTo("open");

        // Year-end rollover (Dec 21, 2026 -> Jan 20, 2027 & Mar 15, 2027 & Oct 31, 2027)
        MvcResult rolloverResult = mockMvc.perform(
                get("/api/compliance/deadlines").param("refDate", "2026-12-21T06:00:00Z"))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode rolloverRoot = objectMapper.readTree(rolloverResult.getResponse().getContentAsString());
        assertThat(findRuleById(rolloverRoot, "gstr-3b").path("urgency").path("daysLeft").asLong()).isEqualTo(30L);
        assertThat(findRuleById(rolloverRoot, "advance-tax").path("urgency").path("daysLeft").asLong()).isEqualTo(84L);
        assertThat(findRuleById(rolloverRoot, "mca-filing").path("dueFormatted").asString()).contains("2027");
    }

    @Test
    void complianceDeadlinesAndRadarRejectInvalidRefDateWith400() throws Exception {
        mockMvc.perform(get("/api/compliance/deadlines").param("refDate", "invalid-date"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false));

        mockMvc.perform(get("/api/compliance/radar-summary").param("refDate", "not-a-date"))
            .andExpect(status().isBadRequest())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void complianceRadarSummaryCalculatesDynamicIndianFiscalQuarter() throws Exception {
        mockMvc.perform(get("/api/compliance/radar-summary").param("refDate", "2028-05-10T06:00:00Z"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.fiscalQuarter").value("FY 2028-29 • Q1"))
            .andExpect(jsonPath("$.counts.total").value(4))
            .andExpect(jsonPath("$.immediateNext.title").isNotEmpty());

        mockMvc.perform(get("/api/compliance/radar-summary").param("refDate", "2026-01-15T06:00:00Z"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.fiscalQuarter").value("FY 2025-26 • Q4"));
    }

    @Test
    void complianceCalendarHandlesZeroBasedMonthsLeapYearsOctoberMcaAndValidation() throws Exception {
        // Month 0 = January 2026 (31 days, Jan 1 2026 is Thursday => offset 3)
        MvcResult janResult = mockMvc.perform(
                get("/api/compliance/calendar").param("year", "2026").param("month", "0"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.year").value(2026))
            .andExpect(jsonPath("$.month").value(0))
            .andExpect(jsonPath("$.daysInMonth").value(31))
            .andExpect(jsonPath("$.startDayOffset").value(3))
            .andReturn();
        JsonNode janRoot = objectMapper.readTree(janResult.getResponse().getContentAsString());
        assertThat(markersForDay(janRoot, 7)).containsExactly("TDS");
        assertThat(markersForDay(janRoot, 11)).containsExactly("GSTR1");
        assertThat(markersForDay(janRoot, 15)).containsExactly("PF_ESI");
        assertThat(markersForDay(janRoot, 20)).containsExactly("GSTR3B");
        assertThat(markersForDay(janRoot, 30)).doesNotContain("MCA");

        // Leap Feb 2024 vs non-leap Feb 2026
        mockMvc.perform(get("/api/compliance/calendar").param("year", "2024").param("month", "1"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.daysInMonth").value(29));
        mockMvc.perform(get("/api/compliance/calendar").param("year", "2026").param("month", "1"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.daysInMonth").value(28));

        // March (month=2) has ADV_TAX on 15th, but NO MCA on 30/31
        MvcResult marResult = mockMvc.perform(
                get("/api/compliance/calendar").param("year", "2026").param("month", "2"))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode marRoot = objectMapper.readTree(marResult.getResponse().getContentAsString());
        assertThat(markersForDay(marRoot, 15)).containsExactlyInAnyOrder("ADV_TAX", "PF_ESI");
        assertThat(markersForDay(marRoot, 30)).doesNotContain("MCA");
        assertThat(markersForDay(marRoot, 31)).doesNotContain("MCA");

        // October (month=9) marks MCA on days 30 & 31
        MvcResult octResult = mockMvc.perform(
                get("/api/compliance/calendar").param("year", "2026").param("month", "9"))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode octRoot = objectMapper.readTree(octResult.getResponse().getContentAsString());
        assertThat(markersForDay(octRoot, 30)).containsExactly("MCA");
        assertThat(markersForDay(octRoot, 31)).containsExactly("MCA");

        // Invalid inputs return HTTP 400 JSON
        for (String[] invalid : List.of(
            new String[]{"2026", "abc"},
            new String[]{"2026", "15"},
            new String[]{"2026", "-1"},
            new String[]{"0", "5"},
            new String[]{"2200", "5"},
            new String[]{"xyz", "5"}
        )) {
            mockMvc.perform(get("/api/compliance/calendar")
                    .param("year", invalid[0])
                    .param("month", invalid[1]))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false));
        }
    }

    @Test
    void officesEndpointsSupportCaseInsensitiveLookupAndJson404() throws Exception {
        mockMvc.perform(get("/api/offices"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.count").value(2))
            .andExpect(jsonPath("$.offices[0].id").value("guwahati"))
            .andExpect(jsonPath("$.offices[1].id").value("naharlagun"))
            .andExpect(jsonPath("$.offices[0].status.statusBadge").isNotEmpty())
            .andExpect(jsonPath("$.offices[0].status.currentIST").isNotEmpty());

        mockMvc.perform(get("/api/offices/GUWAHATI"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.office.id").value("guwahati"))
            .andExpect(jsonPath("$.office.state").value("Assam"))
            .andExpect(jsonPath("$.office.status.statusBadge").isNotEmpty());

        mockMvc.perform(get("/api/offices/naharlagun/status"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.id").value("naharlagun"))
            .andExpect(jsonPath("$.statusBadge").isNotEmpty());

        mockMvc.perform(get("/api/offices/unknown"))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false));

        mockMvc.perform(get("/api/offices/{id}", "<script>alert(1)</script>"))
            .andExpect(status().isNotFound())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false));
    }

    private static JsonNode findRuleById(JsonNode deadlinesResponse, String id) {
        for (JsonNode item : deadlinesResponse.path("deadlines")) {
            if (id.equals(item.path("id").asString())) {
                return item;
            }
        }
        throw new AssertionError("Rule not found in deadlines response: " + id);
    }

    private static List<String> markersForDay(JsonNode calendarRoot, int day) {
        for (JsonNode dayNode : calendarRoot.path("days")) {
            if (dayNode.path("day").asInt() == day) {
                return dayNode.path("markers").valueStream()
                    .map(JsonNode::asString)
                    .toList();
            }
        }
        throw new AssertionError("Day not found in calendar response: " + day);
    }
}
