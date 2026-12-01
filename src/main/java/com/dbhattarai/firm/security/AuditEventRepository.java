package com.dbhattarai.firm.security;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditEventRepository extends JpaRepository<AuditEvent, Long> {

    List<AuditEvent> findTop100ByOrderByOccurredAtIstDescIdDesc();

    List<AuditEvent> findByOccurredAtIstGreaterThanEqualAndOccurredAtIstLessThanEqualOrderByOccurredAtIstAscIdAsc(
            Instant fromInclusive,
            Instant toInclusive);
}
