package com.dbhattarai.firm.security;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.Collectors;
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

    private String resolveCurrentIpHash() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            HttpServletRequest req = attrs.getRequest();
            String remoteAddr = req.getRemoteAddr();
            if (remoteAddr != null && !remoteAddr.isBlank()) {
                return piiCryptoService.hmacSha256(remoteAddr);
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
