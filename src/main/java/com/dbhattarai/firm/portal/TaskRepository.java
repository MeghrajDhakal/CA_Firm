package com.dbhattarai.firm.portal;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data repository for {@link Task} entities with eager association fetching
 * and atomic conditional queries for open-pool claims and releases.
 */
public interface TaskRepository extends JpaRepository<Task, Long> {

    @EntityGraph(attributePaths = {"client", "assignedTo"})
    List<Task> findByAssignedToIdOrderByDeadlineAsc(Long assignedToId);

    @EntityGraph(attributePaths = {"client", "assignedTo"})
    List<Task> findByAssignedToIsNullAndStatusNotOrderByDeadlineAsc(TaskStatus excludedStatus);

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

    long countByAssignedToIdAndStatusNot(Long assignedToId, TaskStatus excludedStatus);

    @Query("SELECT t.assignedTo.id, COUNT(t) FROM Task t "
         + "WHERE t.assignedTo IS NOT NULL AND t.status <> :completed GROUP BY t.assignedTo.id")
    List<Object[]> countOpenTasksGrouped(@Param("completed") TaskStatus completed);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Task t SET t.assignedTo = :assignee, t.updatedAt = :now "
         + "WHERE t.id = :taskId AND t.assignedTo IS NULL AND t.status <> :completed")
    int claimOpenTask(
        @Param("taskId") Long taskId,
        @Param("assignee") User assignee,
        @Param("completed") TaskStatus completed,
        @Param("now") Instant now
    );

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Task t SET t.assignedTo = NULL, t.updatedAt = :now "
         + "WHERE t.id = :taskId AND t.assignedTo.id = :assigneeId AND t.status = :pending")
    int releaseTask(
        @Param("taskId") Long taskId,
        @Param("assigneeId") Long assigneeId,
        @Param("pending") TaskStatus pending,
        @Param("now") Instant now
    );
}
