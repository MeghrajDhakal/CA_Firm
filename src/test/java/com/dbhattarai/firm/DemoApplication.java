package com.dbhattarai.firm;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import org.springframework.boot.SpringApplication;

/**
 * Local standalone demo launcher backed by EmbeddedPostgres (no Docker required).
 * Uses {@code app.bootstrap.allow-generated-dev-password=true} so no static credentials live in code.
 */
public final class DemoApplication {

    private DemoApplication() {
    }

    public static void main(String[] args) throws IOException {
        EmbeddedPostgres pg = EmbeddedPostgres.builder().start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                pg.close();
            } catch (IOException ignored) {
                // Best-effort cleanup
            }
        }));

        System.setProperty("spring.profiles.active", "dev");
        System.setProperty("spring.datasource.url", pg.getJdbcUrl("postgres", "postgres"));
        System.setProperty("spring.datasource.username", "postgres");
        System.setProperty("spring.datasource.password", "postgres");

        SpringApplication.run(FirmApplication.class, args);
    }
}
