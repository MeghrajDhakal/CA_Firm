package com.dbhattarai.firm.practice;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface VaultDocumentRepository extends JpaRepository<VaultDocument, Long> {

    @EntityGraph(attributePaths = {"client", "engagement", "engagement.assignedTo", "uploadedBy"})
    Optional<VaultDocument> findWithDetailsById(Long id);

    @EntityGraph(attributePaths = {"client", "engagement", "uploadedBy"})
    List<VaultDocument> findAllByOrderByCreatedAtDesc();

    @EntityGraph(attributePaths = {"client", "engagement", "uploadedBy"})
    List<VaultDocument> findByEngagementAssignedToIdOrderByCreatedAtDesc(Long userId);

    @EntityGraph(attributePaths = {"client", "engagement", "uploadedBy"})
    List<VaultDocument> findByClientIdOrderByCreatedAtDesc(Long clientId);
}
