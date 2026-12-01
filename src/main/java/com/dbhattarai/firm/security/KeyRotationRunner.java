package com.dbhattarai.firm.security;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * CLI maintenance runner triggered only by {@code --app.rotate-keys=true} (never exposed as HTTP).
 * Supports {@code --app.key-rotation.dry-run=true} and {@code --app.key-rotation.batch-size=100}.
 */
@Component
@ConditionalOnProperty(name = "app.rotate-keys", havingValue = "true")
@Order(Ordered.LOWEST_PRECEDENCE)
public class KeyRotationRunner implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(KeyRotationRunner.class);

    private final KeyRotationService keyRotationService;
    private final ConfigurableApplicationContext applicationContext;
    private final boolean dryRun;
    private final int batchSize;
    private final boolean exitAfterRun;

    public KeyRotationRunner(
            KeyRotationService keyRotationService,
            ConfigurableApplicationContext applicationContext,
            @Value("${app.key-rotation.dry-run:false}") boolean dryRun,
            @Value("${app.key-rotation.batch-size:100}") int batchSize,
            @Value("${app.key-rotation.exit-after-run:true}") boolean exitAfterRun) {
        this.keyRotationService = keyRotationService;
        this.applicationContext = applicationContext;
        this.dryRun = dryRun;
        this.batchSize = batchSize;
        this.exitAfterRun = exitAfterRun;
    }

    @Override
    public void run(String... args) {
        SecurityContext previous = SecurityContextHolder.getContext();
        try {
            SecurityContext systemAdminContext = SecurityContextHolder.createEmptyContext();
            systemAdminContext.setAuthentication(new UsernamePasswordAuthenticationToken(
                    "system-key-rotation",
                    null,
                    List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
            SecurityContextHolder.setContext(systemAdminContext);

            KeyRotationService.KeyRotationReport report = keyRotationService.rotateAll(dryRun, batchSize);
            log.info("CLI Key Rotation Report: activeKey={}, dryRun={}, dbExamined={}, dbRotated={}, "
                            + "dbAlreadyCurrent={}, blobsExamined={}, blobsRotated={}, blobsAlreadyCurrent={}",
                    report.activeKeyVersion(),
                    report.dryRun(),
                    report.dbRowsExamined(),
                    report.dbRowsRotated(),
                    report.dbRowsAlreadyCurrent(),
                    report.vaultBlobsExamined(),
                    report.vaultBlobsRotated(),
                    report.vaultBlobsAlreadyCurrent());
        } finally {
            SecurityContextHolder.setContext(previous);
        }

        if (exitAfterRun) {
            Thread shutdownThread = new Thread(
                    () -> SpringApplication.exit(applicationContext, () -> 0),
                    "key-rotation-exit");
            shutdownThread.setDaemon(false);
            shutdownThread.start();
        }
    }
}
