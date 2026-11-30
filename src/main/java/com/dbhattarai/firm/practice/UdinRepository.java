package com.dbhattarai.firm.practice;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UdinRepository extends JpaRepository<UdinRecord, Long> {

    boolean existsByUdin(String udin);

    boolean existsByEngagementIdAndRevokedFalse(Long engagementId);

    Optional<UdinRecord> findByEngagementIdAndRevokedFalse(Long engagementId);

    @EntityGraph(attributePaths = {"engagement", "client", "signedBy"})
    List<UdinRecord> findAllByOrderByGeneratedAtIstDesc();
}
