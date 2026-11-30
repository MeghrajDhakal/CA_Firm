package com.dbhattarai.firm.portal;

import com.dbhattarai.firm.practice.NotificationOutboxService;
import com.dbhattarai.firm.security.AuditService;
import com.dbhattarai.firm.security.FirmUserDetails;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service handling portal task, open pool claims/releases, assignment, and client workflows
 * with strict RBAC and DTO isolation.
 */
@Service
public class TaskService {

    private final TaskRepository taskRepository;
    private final ClientRepository clientRepository;
    private final UserRepository userRepository;
    private final NotificationOutboxService notificationOutboxService;
    private final AuditService auditService;
    private final int maxActivePerEmployee;

    public TaskService(
        TaskRepository taskRepository,
        ClientRepository clientRepository,
        UserRepository userRepository,
        NotificationOutboxService notificationOutboxService,
        AuditService auditService,
        @Value("${app.tasks.max-active-per-employee:10}") int maxActivePerEmployee
    ) {
        this.taskRepository = taskRepository;
        this.clientRepository = clientRepository;
        this.userRepository = userRepository;
        this.notificationOutboxService = notificationOutboxService;
        this.auditService = auditService;
        this.maxActivePerEmployee = Math.max(1, maxActivePerEmployee);
    }

    /**
     * Lists tasks visible to the authenticated user: all {@link AdminTaskDto} for admins,
     * or only assigned {@link EmployeeTaskDto} (no financial fields) for employees.
     */
    @Transactional(readOnly = true)
    public List<?> getTasksForCurrentUser(Authentication authentication) {
        Actor actor = resolveActor(authentication);
        if (actor.isAdmin()) {
            return taskRepository.findAllByOrderByDeadlineAsc().stream()
                .map(AdminTaskDto::from)
                .toList();
        }
        return taskRepository.findByAssignedToIdOrderByDeadlineAsc(actor.userId()).stream()
            .map(EmployeeTaskDto::from)
            .toList();
    }

    /**
     * Lists unassigned, non-COMPLETED tasks ordered by deadline.
     * Admins receive {@link AdminTaskDto}; employees receive restricted {@link EmployeeTaskDto}.
     */
    @Transactional(readOnly = true)
    public List<?> getOpenPoolTasks(Authentication authentication) {
        Actor actor = resolveActor(authentication);
        List<Task> poolTasks = taskRepository.findByAssignedToIsNullAndStatusNotOrderByDeadlineAsc(TaskStatus.COMPLETED);
        if (actor.isAdmin()) {
            return poolTasks.stream()
                .map(AdminTaskDto::from)
                .toList();
        }
        return poolTasks.stream()
            .map(EmployeeTaskDto::from)
            .toList();
    }

    /**
     * Fetches a single task for the authenticated user, enforcing ownership for employees.
     */
    @Transactional(readOnly = true)
    public Object getTaskByIdForCurrentUser(Long taskId, Authentication authentication) {
        Actor actor = resolveActor(authentication);
        Task task = taskRepository.findWithDetailsById(taskId)
            .orElseThrow(() -> new ResourceNotFoundException("Task not found: " + taskId));

        if (actor.isAdmin()) {
            return AdminTaskDto.from(task);
        }
        enforceTaskOwnership(task, actor);
        return EmployeeTaskDto.from(task);
    }

    /**
     * Creates a new engagement task (admin-only), validating non-negative BigDecimal amount
     * and optional assignee (null places the task into the open pool).
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public AdminTaskDto createTask(CreateTaskRequest request) {
        String cleanTitle = sanitizeRequired(request.title(), "Task title");
        String cleanDescription = sanitizeOptional(request.description(), true);

        BigDecimal rawAmount = request.amount() != null ? request.amount() : BigDecimal.ZERO;
        if (rawAmount.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Amount must be >= 0");
        }
        BigDecimal scaledAmount = rawAmount.setScale(2, RoundingMode.HALF_UP);

        Client client = clientRepository.findById(request.clientId())
            .orElseThrow(() -> new ResourceNotFoundException("Client not found: " + request.clientId()));
        User assignee = request.assignedToId() != null
            ? resolveEligibleAssignee(request.assignedToId())
            : null;

        Task task = new Task();
        task.setTitle(cleanTitle);
        task.setDescription(cleanDescription);
        task.setStatus(request.status() != null ? request.status() : TaskStatus.PENDING);
        task.setDeadline(request.deadline());
        task.setClient(client);
        task.setAssignedTo(assignee);
        task.setAmount(scaledAmount);
        task.setBillingStatus(BillingStatus.UNBILLED);

        Task saved = taskRepository.save(task);
        if (assignee != null) {
            notificationOutboxService.enqueueTaskAssignedAlert(
                saved.getId(),
                saved.getTitle(),
                saved.getDeadline(),
                assignee.getUsername()
            );
        }
        auditService.record(
            "TASK_CREATED",
            "TASK",
            String.valueOf(saved.getId()),
            "SUCCESS",
            "Created engagement task for client " + client.getId()
                + (assignee != null ? " assigned to " + assignee.getUsername() : " in open pool")
        );
        return AdminTaskDto.from(saved);
    }

    /**
     * Atomically claims an open-pool task after enforcing the per-employee active work cap under a row lock.
     */
    @Transactional
    public EmployeeTaskDto claimTask(Long taskId, Authentication authentication) {
        Actor actor = resolveActor(authentication);
        User assignee = userRepository.findByIdForUpdate(actor.userId())
            .orElseThrow(() -> new IllegalArgumentException("Assignee user does not exist: " + actor.userId()));
        validateEligibleAssignee(assignee);

        long activeCount = taskRepository.countByAssignedToIdAndStatusNot(assignee.getId(), TaskStatus.COMPLETED);
        if (activeCount >= maxActivePerEmployee) {
            throw new ConflictException(
                "Active task limit reached (" + maxActivePerEmployee + "); complete an existing task before claiming more"
            );
        }

        int updated = taskRepository.claimOpenTask(taskId, assignee, TaskStatus.COMPLETED, Instant.now());
        if (updated == 0) {
            if (!taskRepository.existsById(taskId)) {
                throw new ResourceNotFoundException("Task not found: " + taskId);
            }
            throw new ConflictException("Task is already taken by someone else");
        }

        Task claimed = taskRepository.findWithDetailsById(taskId)
            .orElseThrow(() -> new ResourceNotFoundException("Task not found: " + taskId));
        auditService.record(
            "TASK_CLAIMED",
            "TASK",
            String.valueOf(taskId),
            "SUCCESS",
            "Claimed open-pool task as " + assignee.getUsername()
        );
        return EmployeeTaskDto.from(claimed);
    }

    /**
     * Atomically returns the current assignee's PENDING task back to the open pool.
     */
    @Transactional
    public EmployeeTaskDto releaseTask(Long taskId, Authentication authentication) {
        Actor actor = resolveActor(authentication);
        int updated = taskRepository.releaseTask(taskId, actor.userId(), TaskStatus.PENDING, Instant.now());
        if (updated == 0) {
            Task existing = taskRepository.findWithDetailsById(taskId)
                .orElseThrow(() -> new ResourceNotFoundException("Task not found: " + taskId));
            if (existing.getAssignedTo() == null || !existing.getAssignedTo().getId().equals(actor.userId())) {
                throw new AccessDeniedException("Only the current assignee can release this task");
            }
            if (existing.getStatus() != TaskStatus.PENDING) {
                throw new ConflictException("Task has already started; ask an admin to reassign");
            }
            throw new ConflictException("Task could not be released");
        }

        Task released = taskRepository.findWithDetailsById(taskId)
            .orElseThrow(() -> new ResourceNotFoundException("Task not found: " + taskId));
        auditService.record(
            "TASK_RELEASED",
            "TASK",
            String.valueOf(taskId),
            "SUCCESS",
            "Returned PENDING task to open pool"
        );
        return EmployeeTaskDto.from(released);
    }

    /**
     * Admin-only task assignment, reassignment, or unassignment back to the open pool.
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public AdminTaskDto updateTaskAssignee(Long taskId, UpdateTaskAssigneeRequest request) {
        Task task = taskRepository.findWithDetailsById(taskId)
            .orElseThrow(() -> new ResourceNotFoundException("Task not found: " + taskId));

        User previous = task.getAssignedTo();
        String fromLabel = previous != null
            ? previous.getUsername() + " (#" + previous.getId() + ")"
            : "open pool";

        Long nextAssigneeId = request != null ? request.assigneeId() : null;
        if (nextAssigneeId == null) {
            task.setAssignedTo(null);
            Task saved = taskRepository.save(task);
            auditService.record(
                "TASK_UNASSIGNED",
                "TASK",
                String.valueOf(saved.getId()),
                "SUCCESS",
                fromLabel + " -> open pool"
            );
            return AdminTaskDto.from(saved);
        }

        User nextAssignee = resolveEligibleAssignee(nextAssigneeId);
        task.setAssignedTo(nextAssignee);
        Task saved = taskRepository.save(task);
        if (previous == null || !previous.getId().equals(nextAssignee.getId())) {
            notificationOutboxService.enqueueTaskAssignedAlert(
                saved.getId(),
                saved.getTitle(),
                saved.getDeadline(),
                nextAssignee.getUsername()
            );
        }
        String toLabel = nextAssignee.getUsername() + " (#" + nextAssignee.getId() + ")";
        auditService.record(
            "TASK_ASSIGNED",
            "TASK",
            String.valueOf(saved.getId()),
            "SUCCESS",
            fromLabel + " -> " + toLabel
        );
        return AdminTaskDto.from(saved);
    }

    /**
     * Updates task workflow status for admins (any task) or assigned employees (own tasks only).
     */
    @Transactional
    public Object updateTaskStatus(Long taskId, UpdateTaskStatusRequest request, Authentication authentication) {
        Actor actor = resolveActor(authentication);
        Task task = taskRepository.findWithDetailsById(taskId)
            .orElseThrow(() -> new ResourceNotFoundException("Task not found: " + taskId));

        if (!actor.isAdmin()) {
            enforceTaskOwnership(task, actor);
        }

        task.setStatus(request.status());
        Task saved = taskRepository.save(task);
        auditService.record(
            "TASK_STATUS_UPDATED",
            "TASK",
            String.valueOf(saved.getId()),
            "SUCCESS",
            "Updated task status to " + saved.getStatus().name()
        );
        return actor.isAdmin() ? AdminTaskDto.from(saved) : EmployeeTaskDto.from(saved);
    }

    /**
     * Lists all clients sorted alphabetically (admin-only).
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public List<ClientDto> getAllClients() {
        auditService.record("CLIENTS_VIEWED", "CLIENT", "all", "SUCCESS", "Listed client master records");
        return clientRepository.findAllByOrderByNameAsc().stream()
            .map(ClientDto::from)
            .toList();
    }

    /**
     * Creates a new firm client record (admin-only).
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public ClientDto createClient(CreateClientRequest request) {
        String cleanName = sanitizeRequired(request.name(), "Client name");
        String cleanPhone = sanitizeRequired(request.phone(), "Phone");
        String cleanPan = sanitizeOptional(request.pan(), false);
        String cleanGstin = sanitizeOptional(request.gstin(), false);
        String cleanEmail = sanitizeOptional(request.email(), false);
        String cleanHub = sanitizeOptional(request.officeHub(), false);

        Client client = new Client(
            cleanName,
            cleanPan != null ? cleanPan.toUpperCase() : null,
            cleanGstin != null ? cleanGstin.toUpperCase() : null,
            cleanPhone,
            cleanEmail,
            cleanHub != null ? cleanHub.toLowerCase() : "guwahati"
        );
        Client saved = clientRepository.save(client);
        auditService.record("CLIENT_CREATED", "CLIENT", String.valueOf(saved.getId()), "SUCCESS", "Created client record");
        return ClientDto.from(saved);
    }

    /**
     * Validates that an assignee exists, is enabled, and holds ROLE_EMPLOYEE or ROLE_ADMIN.
     * Rejects disabled accounts, missing users, or ROLE_CLIENT accounts with HTTP 400.
     */
    public User resolveEligibleAssignee(Long userId) {
        if (userId == null) {
            throw new IllegalArgumentException("Assignee user ID is required");
        }
        User user = userRepository.findById(userId)
            .orElseThrow(() -> new IllegalArgumentException("Assignee user does not exist: " + userId));
        return validateEligibleAssignee(user);
    }

    private static User validateEligibleAssignee(User user) {
        if (!user.isEnabled()) {
            throw new IllegalArgumentException("Cannot assign task to a disabled user");
        }
        String role = user.getRole() != null ? user.getRole().trim().toUpperCase() : "";
        if (!"ROLE_EMPLOYEE".equals(role) && !"ROLE_ADMIN".equals(role)) {
            throw new IllegalArgumentException("Assignee must hold ROLE_EMPLOYEE or ROLE_ADMIN");
        }
        return user;
    }

    private void enforceTaskOwnership(Task task, Actor actor) {
        if (task.getAssignedTo() == null || !task.getAssignedTo().getId().equals(actor.userId())) {
            throw new AccessDeniedException("You are not authorized to access this task");
        }
    }

    private Actor resolveActor(Authentication authentication) {
        if (authentication == null
            || !authentication.isAuthenticated()
            || authentication instanceof AnonymousAuthenticationToken) {
            throw new AccessDeniedException("Authentication required");
        }

        boolean isAdmin = hasRole(authentication, "ROLE_ADMIN");
        boolean isEmployee = hasRole(authentication, "ROLE_EMPLOYEE");
        if (!isAdmin && !isEmployee) {
            throw new AccessDeniedException("Insufficient portal role");
        }

        Long userId = null;
        if (authentication.getPrincipal() instanceof FirmUserDetails firmUser) {
            userId = firmUser.getId();
        }
        if (userId == null) {
            userId = userRepository.findByUsernameIgnoreCase(authentication.getName())
                .map(User::getId)
                .orElseThrow(() -> new AccessDeniedException("Authenticated user not found"));
        }

        return new Actor(userId, isAdmin);
    }

    private static boolean hasRole(Authentication authentication, String role) {
        return authentication.getAuthorities().stream()
            .anyMatch(authority -> role.equals(authority.getAuthority()));
    }

    private static String sanitizeRequired(String raw, String fieldLabel) {
        String clean = sanitizeOptional(raw, false);
        if (clean == null || clean.isBlank()) {
            throw new IllegalArgumentException(fieldLabel + " is required");
        }
        return clean;
    }

    private static String sanitizeOptional(String raw, boolean preserveNewlines) {
        if (raw == null) {
            return null;
        }
        String pattern = preserveNewlines
            ? "[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F<>]"
            : "[\\u0000-\\u001F\\u007F<>]";
        String cleaned = raw.replaceAll(pattern, "").trim();
        return cleaned.isEmpty() ? null : cleaned;
    }

    private record Actor(Long userId, boolean isAdmin) {
    }
}
