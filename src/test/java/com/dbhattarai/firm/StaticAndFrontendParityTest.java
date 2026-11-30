package com.dbhattarai.firm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Verifies Spring Boot static assets, Thymeleaf landing page landmarks,
 * and DOM ID synchronization with client JavaScript controllers.
 */
class StaticAndFrontendParityTest extends AbstractIntegrationTest {

    private static final Pattern GET_ELEMENT_BY_ID_PATTERN =
        Pattern.compile("getElementById\\(['\"]([A-Za-z0-9_-]+)['\"]\\)");

    @Test
    void staticPublicCssAndJsExistAndAreNonEmpty() throws IOException {
        Path staticRoot = Path.of("src/main/resources/static");
        List<String> expectedFiles = List.of(
            "css/styles.css",
            "css/fonts.css",
            "fonts/inter-latin.woff2",
            "fonts/playfair-display-latin.woff2",
            "fonts/playfair-display-italic-latin.woff2",
            "fonts/material-symbols-outlined.woff2",
            "js/app.js",
            "js/drawer.js",
            "js/compliance.js",
            "js/consultation.js",
            "js/portal.js"
        );

        for (String relative : expectedFiles) {
            Path migratedFile = staticRoot.resolve(relative);
            assertThat(migratedFile)
                .as("Static file %s", relative)
                .exists()
                .isRegularFile();
            assertThat(Files.size(migratedFile))
                .as("Non-empty static file %s", relative)
                .isPositive();
        }
    }

    @Test
    void staticAssetsExistAndAreNonEmpty() throws IOException {
        Path staticAssetsDir = Path.of("src/main/resources/static/assets");
        List<String> expectedAssets = List.of(
            "ca-logo-256.webp",
            "ca-logo.png",
            "ca-logo.webp",
            "ca-partner-640.webp",
            "ca-partner.jpg",
            "ca-partner.webp"
        );

        for (String assetName : expectedAssets) {
            Path migratedAsset = staticAssetsDir.resolve(assetName);
            assertThat(migratedAsset)
                .as("Static asset %s", assetName)
                .exists()
                .isRegularFile();
            assertThat(Files.size(migratedAsset))
                .as("Non-empty static asset %s", assetName)
                .isPositive();
        }
    }

    @Test
    void staticAssetHttpEndpointsServeExactBytes() throws Exception {
        List<String[]> endpoints = List.of(
            new String[]{"/css/styles.css", "src/main/resources/static/css/styles.css"},
            new String[]{"/js/app.js", "src/main/resources/static/js/app.js"},
            new String[]{"/js/drawer.js", "src/main/resources/static/js/drawer.js"},
            new String[]{"/js/compliance.js", "src/main/resources/static/js/compliance.js"},
            new String[]{"/js/consultation.js", "src/main/resources/static/js/consultation.js"},
            new String[]{"/js/portal.js", "src/main/resources/static/js/portal.js"},
            new String[]{"/assets/ca-logo.png", "src/main/resources/static/assets/ca-logo.png"},
            new String[]{"/assets/ca-partner.webp", "src/main/resources/static/assets/ca-partner.webp"}
        );

        for (String[] pair : endpoints) {
            byte[] expectedBytes = Files.readAllBytes(Path.of(pair[1]));
            mockMvc.perform(get(pair[0]))
                .andExpect(status().isOk())
                .andExpect(content().bytes(expectedBytes));
        }
    }

    @Test
    void landingPageRendersExpectedLandmarksAndAllClientJsDomIds() throws Exception {
        MvcResult result = mockMvc.perform(get("/"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andReturn();

        String html = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        String cspHeader = result.getResponse().getHeader("Content-Security-Policy");
        assertThat(cspHeader)
            .isNotNull()
            .contains("script-src 'self' 'nonce-")
            .contains("font-src 'self'")
            .doesNotContain("fonts.googleapis.com")
            .doesNotContain("fonts.gstatic.com");
        assertThat(cspHeader.split("script-src")[1].split(";")[0]).doesNotContain("'unsafe-inline'");

        Matcher nonceHeaderMatcher = Pattern.compile("'nonce-([A-Za-z0-9+/=]+)'").matcher(cspHeader);
        assertThat(nonceHeaderMatcher.find()).isTrue();
        String expectedNonce = nonceHeaderMatcher.group(1);

        assertThat(html)
            .contains("<title>D Bhattarai &amp; Co | Chartered Accountants (Guwahati &amp; Naharlagun)</title>")
            .contains("<script nonce=\"" + expectedNonce + "\">")
            .contains("css/fonts.css")
            .doesNotContain("fonts.googleapis.com")
            .doesNotContain("fonts.gstatic.com")
            .contains("id=\"main-content\"")
            .contains("id=\"consultationForm\"")
            .contains("id=\"executiveSlideDrawer\"")
            .contains("id=\"legalNoticeDialog\"")
            .contains("css/styles.css")
            .contains("js/app.js")
            .contains("js/drawer.js")
            .contains("js/compliance.js")
            .contains("js/consultation.js")
            .contains("\"@type\": \"AccountingService\"")
            .contains("id=\"guwahatiStatusText\"")
            .contains("id=\"naharlagunStatusText\"")
            .doesNotContain("th:replace")
            .doesNotContain("th:block")
            .doesNotContain("Whitelabel Error Page");

        List<String> jsFiles = List.of("app.js", "drawer.js", "compliance.js", "consultation.js");
        List<String> missingIds = new ArrayList<>();

        for (String jsFile : jsFiles) {
            String source = Files.readString(Path.of("src/main/resources/static/js", jsFile), StandardCharsets.UTF_8);
            Matcher matcher = GET_ELEMENT_BY_ID_PATTERN.matcher(source);
            while (matcher.find()) {
                String domId = matcher.group(1);
                if (!html.contains("id=\"" + domId + "\"") && !html.contains("id='" + domId + "'")) {
                    missingIds.add(jsFile + ": #" + domId);
                }
            }
        }

        assertThat(missingIds)
            .as("All DOM IDs referenced by src/main/resources/static/js/*.js must exist in GET / HTML")
            .isEmpty();

        mockMvc.perform(get("/static"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"));
    }
}
