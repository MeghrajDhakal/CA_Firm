package com.dbhattarai.firm.config;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

/**
 * Translates cloud-style {@code DATABASE_URL=postgresql://user:pass@host:port/db?sslmode=require}
 * (as issued by Neon, Render, Supabase, or Railway) into standard Spring {@code DB_URL},
 * {@code DB_USERNAME}, and {@code DB_PASSWORD} properties when {@code jdbc:} is not already used.
 */
public class DatabaseUrlEnvironmentPostProcessor implements EnvironmentPostProcessor, Ordered {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        String rawDbUrl = environment.getProperty("DB_URL");
        String rawDatabaseUrl = environment.getProperty("DATABASE_URL");

        String candidate = null;
        if (hasLibpqScheme(rawDbUrl)) {
            candidate = rawDbUrl.trim();
        } else if ((rawDbUrl == null || rawDbUrl.isBlank()) && hasLibpqScheme(rawDatabaseUrl)) {
            candidate = rawDatabaseUrl.trim();
        }

        if (candidate == null) {
            return;
        }

        ParsedJdbc parsed = parsePostgresUri(candidate);
        Map<String, Object> overrides = new LinkedHashMap<>();
        overrides.put("DB_URL", parsed.jdbcUrl());

        String existingUser = environment.getProperty("DB_USERNAME");
        if ((existingUser == null || existingUser.isBlank()) && parsed.username() != null) {
            overrides.put("DB_USERNAME", parsed.username());
        }
        String existingPass = environment.getProperty("DB_PASSWORD");
        if ((existingPass == null || existingPass.isBlank()) && parsed.password() != null) {
            overrides.put("DB_PASSWORD", parsed.password());
        }

        environment.getPropertySources().addFirst(new MapPropertySource("cloudDatabaseUrlOverrides", overrides));
    }

    static ParsedJdbc parsePostgresUri(String rawUri) {
        String normalized = rawUri.trim();
        if (normalized.startsWith("postgres://")) {
            normalized = "postgresql://" + normalized.substring("postgres://".length());
        }
        URI uri = URI.create(normalized);
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new IllegalStateException("Invalid PostgreSQL URI in DATABASE_URL / DB_URL: missing host.");
        }
        int port = uri.getPort() > 0 ? uri.getPort() : 5432;
        String path = (uri.getPath() == null || uri.getPath().isEmpty()) ? "/postgres" : uri.getPath();
        String query = uri.getRawQuery();

        StringBuilder jdbc = new StringBuilder("jdbc:postgresql://")
                .append(host)
                .append(':')
                .append(port)
                .append(path);
        if (query != null && !query.isBlank()) {
            jdbc.append('?').append(query);
        }

        String username = null;
        String password = null;
        String rawUserInfo = uri.getRawUserInfo();
        if (rawUserInfo != null && !rawUserInfo.isEmpty()) {
            int colon = rawUserInfo.indexOf(':');
            if (colon >= 0) {
                username = urlDecode(rawUserInfo.substring(0, colon));
                password = urlDecode(rawUserInfo.substring(colon + 1));
            } else {
                username = urlDecode(rawUserInfo);
            }
        }

        return new ParsedJdbc(jdbc.toString(), username, password);
    }

    private static boolean hasLibpqScheme(String value) {
        if (value == null) {
            return false;
        }
        String trimmed = value.trim();
        return trimmed.startsWith("postgres://") || trimmed.startsWith("postgresql://");
    }

    private static String urlDecode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 20;
    }

    record ParsedJdbc(String jdbcUrl, String username, String password) {}
}
