package com.dbhattarai.firm.practice;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EngagementRepository extends JpaRepository<Engagement, Long> {

    @EntityGraph(attributePaths = {"client", "assignedTo", "partner"})
    List<Engagement> findAllByOrderByDueDateAscIdDesc();

    @EntityGraph(attributePaths = {"client", "assignedTo", "partner"})
    List<Engagement> findByAssignedToIdOrderByDueDateAscIdDesc(Long assignedToId);

    @EntityGraph(attributePaths = {"client", "assignedTo", "partner"})
    List<Engagement> findByClientIdOrderByDueDateAscIdDesc(Long clientId);

    @EntityGraph(attributePaths = {"client", "assignedTo", "partner"})
    Optional<Engagement> findWithDetailsById(Long id);
}
