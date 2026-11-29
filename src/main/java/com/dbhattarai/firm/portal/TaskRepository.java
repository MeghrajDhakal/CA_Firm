package com.dbhattarai.firm.portal;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data repository for {@link Task} entities with eager association fetching.
 */
public interface TaskRepository extends JpaRepository<Task, Long> {

    @EntityGraph(attributePaths = {"client", "assignedTo"})
    List<Task> findByAssignedToIdOrderByDeadlineAsc(Long assignedToId);

    @EntityGraph(attributePaths = {"client", "assignedTo"})
    List<Task> findAllByOrderByDeadlineAsc();

    @EntityGraph(attributePaths = {"client", "assignedTo"})
    Optional<Task> findWithDetailsById(Long id);

    @Override
    @EntityGraph(attributePaths = {"client", "assignedTo"})
    Optional<Task> findById(Long id);

    @EntityGraph(attributePaths = {"client", "assignedTo"})
    List<Task> findByClientIdOrderByDeadlineAsc(Long clientId);

    @EntityGraph(attributePaths = {"client", "assignedTo"})
    List<Task> findByStatusOrderByDeadlineAsc(TaskStatus status);

    @EntityGraph(attributePaths = {"client", "assignedTo"})
    List<Task> findByBillingStatusOrderByDeadlineAsc(BillingStatus billingStatus);
}
