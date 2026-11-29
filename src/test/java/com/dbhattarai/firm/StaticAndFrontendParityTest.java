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
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Verifies byte-for-byte static asset parity, Thymeleaf landing page landmarks,
 * and DOM ID synchronization with client JavaScript controllers.
 */
class StaticAndFrontendParityTest extends AbstractIntegrationTest {

    private static final Pattern GET_ELEMENT_BY_ID_PATTERN =
        Pattern.compile("getElementById\\(['\"]([A-Za-z0-9_-]+)['\"]\\)");

    @Test
    void staticPublicCssAndJsMatchSourceByteForByte() throws IOException {
        Path srcPublic = Path.of("src/public");
        Path staticRoot = Path.of("src/main/resources/static");

        List<Path> sourceFiles;
        try (Stream<Path> walk = Files.walk(srcPublic)) {
            sourceFiles = walk.filter(Files::isRegularFile).sorted().toList();
        }
        assertThat(sourceFiles).isNotEmpty();

        for (Path sourceFile : sourceFiles) {
            Path relative = srcPublic.relativize(sourceFile);
            Path migratedFile = staticRoot.resolve(relative);
            assertThat(migratedFile)
                .as("Migrated static file for %s", relative)
                .exists()
                .isRegularFile();
            assertThat(Files.readAllBytes(migratedFile))
                .as("Byte-for-byte parity for %s", relative)
                .isEqualTo(Files.readAllBytes(sourceFile));
        }
    }

    @Test
    void staticAssetsMatchRootAssetsByteForByte() throws IOException {
        Path assetsDir = Path.of("assets");
        Path staticAssetsDir = Path.of("src/main/resources/static/assets");

        List<Path> assetFiles;
        try (Stream<Path> walk = Files.walk(assetsDir)) {
            assetFiles = walk.filter(Files::isRegularFile).sorted().toList();
        }
        assertThat(assetFiles).hasSize(6);

        for (Path assetFile : assetFiles) {
            Path relative = assetsDir.relativize(assetFile);
            Path migratedAsset = staticAssetsDir.resolve(relative);
            assertThat(migratedAsset)
                .as("Migrated asset file for %s", relative)
                .exists()
                .isRegularFile();
            assertThat(Files.readAllBytes(migratedAsset))
                .as("Byte-for-byte parity for asset %s", relative)
                .isEqualTo(Files.readAllBytes(assetFile));
        }
    }

    @Test
    void staticAssetHttpEndpointsServeExactBytes() throws Exception {
        List<String[]> endpoints = List.of(
            new String[]{"/css/styles.css", "src/public/css/styles.css"},
            new String[]{"/js/app.js", "src/public/js/app.js"},
            new String[]{"/js/drawer.js", "src/public/js/drawer.js"},
            new String[]{"/js/compliance.js", "src/public/js/compliance.js"},
            new String[]{"/js/consultation.js", "src/public/js/consultation.js"},
            new String[]{"/assets/ca-logo.png", "assets/ca-logo.png"},
            new String[]{"/assets/ca-partner.webp", "assets/ca-partner.webp"}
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

        assertThat(html)
            .contains("<title>D Bhattarai &amp; Co | Chartered Accountants (Guwahati &amp; Naharlagun)</title>")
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
            String source = Files.readString(Path.of("src/public/js", jsFile), StandardCharsets.UTF_8);
            Matcher matcher = GET_ELEMENT_BY_ID_PATTERN.matcher(source);
            while (matcher.find()) {
                String domId = matcher.group(1);
                if (!html.contains("id=\"" + domId + "\"") && !html.contains("id='" + domId + "'")) {
                    missingIds.add(jsFile + ": #" + domId);
                }
            }
        }

        assertThat(missingIds)
            .as("All DOM IDs referenced by src/public/js/*.js must exist in GET / HTML")
            .isEmpty();

        mockMvc.perform(get("/static"))
            .andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"));
    }
}
