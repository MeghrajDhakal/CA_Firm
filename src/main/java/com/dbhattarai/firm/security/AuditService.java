package com.dbhattarai.firm.security;

import jakarta.servlet.http.HttpServletRequest;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.stream.Collectors;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVPrinter;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Append-only audit logging service capturing authentication, PII reads, billing mutations,
 * UDIN sign-offs, and vault operations.
 */
@Service
public class AuditService {

    private static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");
    private static final Instant MIN_BOUND = Instant.parse("1970-01-01T00:00:00Z");
    private static final Instant MAX_BOUND = Instant.parse("9999-12-31T23:59:59.999999Z");
    private static final String[] EXPORT_CSV_HEADERS = {
        "id",
        "occurred_at_ist",
        "actor_username",
        "actor_role",
        "ip_hash",
        "action",
        "resource_type",
        "resource_id",
        "outcome",
        "details"
    };

    private final AuditEventRepository auditEventRepository;
    private final PiiCryptoService piiCryptoService;

    public AuditService(AuditEventRepository auditEventRepository, PiiCryptoService piiCryptoService) {
        this.auditEventRepository = auditEventRepository;
        this.piiCryptoService = piiCryptoService;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(String action, String resourceType, String resourceId, String outcome, String details) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        String actorUsername = (auth != null && auth.isAuthenticated()) ? auth.getName() : "anonymous";
        String actorRole = (auth != null && auth.getAuthorities() != null)
                ? auth.getAuthorities().stream()
                        .map(GrantedAuthority::getAuthority)
                        .collect(Collectors.joining(","))
                : "";
        recordAs(actorUsername, actorRole, action, resourceType, resourceId, outcome, details);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordAs(
            String actorUsername,
            String actorRole,
            String action,
            String resourceType,
            String resourceId,
            String outcome,
            String details) {
        AuditEvent event = new AuditEvent();
        event.setOccurredAtIst(Instant.now());
        event.setActorUsername(truncate(actorUsername, 80));
        event.setActorRole(truncate(actorRole, 60));
        event.setIpHash(resolveCurrentIpHash());
        event.setAction(truncate(action, 80));
        event.setResourceType(truncate(resourceType, 60));
        event.setResourceId(truncate(resourceId, 120));
        event.setOutcome(truncate(outcome, 30));
        event.setDetails(truncate(details, 500));
        auditEventRepository.save(event);
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public List<AuditEventDto> getRecentEvents() {
        return auditEventRepository.findTop100ByOrderByOccurredAtIstDescIdDesc().stream()
                .map(e -> new AuditEventDto(
                        e.getId(),
                        e.getOccurredAtIst().atZone(IST_ZONE).toOffsetDateTime().toString(),
                        e.getActorUsername(),
                        e.getActorRole(),
                        e.getIpHash(),
                        e.getAction(),
                        e.getResourceType(),
                        e.getResourceId(),
                        e.getOutcome(),
                        e.getDetails()))
                .toList();
    }

    /**
     * Exports append-only audit events within an optional {@code [from, to]} date/timestamp window
     * as UTF-8 CSV (CERT-In >= 180-day traceability), recording the export itself in the ledger.
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public byte[] exportEventsCsv(String fromRaw, String toRaw) {
        Instant fromInstant = parseBound(fromRaw, true);
        Instant toInstant = parseBound(toRaw, false);
        if (fromInstant.isAfter(toInstant)) {
            throw new IllegalArgumentException("'from' date/timestamp must not be after 'to'");
        }

        List<AuditEvent> events = auditEventRepository
                .findByOccurredAtIstGreaterThanEqualAndOccurredAtIstLessThanEqualOrderByOccurredAtIstAscIdAsc(
                        fromInstant, toInstant);

        CSVFormat csvFormat = CSVFormat.DEFAULT.builder()
                .setHeader(EXPORT_CSV_HEADERS)
                .get();

        byte[] csvBytes;
        try (
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                OutputStreamWriter writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
                CSVPrinter printer = new CSVPrinter(writer, csvFormat)
        ) {
            for (AuditEvent event : events) {
                printer.printRecord(
                        event.getId(),
                        event.getOccurredAtIst().atZone(IST_ZONE).toOffsetDateTime().toString(),
                        safeCsv(event.getActorUsername()),
                        safeCsv(event.getActorRole()),
                        safeCsv(event.getIpHash()),
                        safeCsv(event.getAction()),
                        safeCsv(event.getResourceType()),
                        safeCsv(event.getResourceId()),
                        safeCsv(event.getOutcome()),
                        safeCsv(event.getDetails()));
            }
            printer.flush();
            csvBytes = out.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to generate audit CSV export", ex);
        }

        String rangeLabel = (hasText(fromRaw) ? fromRaw.trim() : "*") + ".." + (hasText(toRaw) ? toRaw.trim() : "*");
        record(
                "AUDIT_EVENTS_EXPORTED",
                "AUDIT_EVENT",
                rangeLabel,
                "SUCCESS",
                "Exported " + events.size() + " audit event(s) as CSV");
        return csvBytes;
    }

    private static Instant parseBound(String raw, boolean startOfWindow) {
        if (!hasText(raw)) {
            return startOfWindow ? MIN_BOUND : MAX_BOUND;
        }
        String trimmed = raw.trim();
        try {
            LocalDate dateOnly = LocalDate.parse(trimmed);
            return startOfWindow
                    ? dateOnly.atStartOfDay(IST_ZONE).toInstant()
                    : dateOnly.plusDays(1).atStartOfDay(IST_ZONE).toInstant().minusNanos(1);
        } catch (DateTimeParseException ignored) {
            // Try full ISO-8601 OffsetDateTime or Instant below
        }
        try {
            return OffsetDateTime.parse(trimmed).toInstant();
        } catch (DateTimeParseException ignored) {
            // Try UTC Instant below
        }
        try {
            return Instant.parse(trimmed);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException(
                    "Invalid date/timestamp parameter '" + trimmed + "'. Use YYYY-MM-DD or ISO-8601 timestamp.");
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String safeCsv(String value) {
        return value != null ? value : "";
    }

    private String resolveCurrentIpHash() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            HttpServletRequest req = attrs.getRequest();
            String clientIp = ClientIpResolver.resolveClientIp(req);
            if (!"unknown".equals(clientIp)) {
                return piiCryptoService.hmacSha256(clientIp);
            }
        }
        return null;
    }

    private static String truncate(String val, int maxLen) {
        if (val == null) {
            return null;
        }
        return val.length() <= maxLen ? val : val.substring(0, maxLen);
    }

    public record AuditEventDto(
            Long id,
            String occurredAtIst,
            String actorUsername,
            String actorRole,
            String ipHash,
            String action,
            String resourceType,
            String resourceId,
            String outcome,
            String details) {}
}
