package com.dbhattarai.firm.portal;

import com.dbhattarai.firm.security.AuditService;
import com.dbhattarai.firm.security.FirmUserDetails;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service handling portal task and client workflows with strict RBAC and DTO isolation.
 */
@Service
public class TaskService {

    private final TaskRepository taskRepository;
    private final ClientRepository clientRepository;
    private final UserRepository userRepository;
    private final AuditService auditService;

    public TaskService(
        TaskRepository taskRepository,
        ClientRepository clientRepository,
        UserRepository userRepository,
        AuditService auditService
    ) {
        this.taskRepository = taskRepository;
        this.clientRepository = clientRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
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
     * Creates a new engagement task (admin-only), validating non-negative BigDecimal amount.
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
        User assignee = userRepository.findById(request.assignedToId())
            .orElseThrow(() -> new ResourceNotFoundException("Assigned user not found: " + request.assignedToId()));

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
        auditService.record(
            "TASK_CREATED",
            "TASK",
            String.valueOf(saved.getId()),
            "SUCCESS",
            "Created engagement task for client " + client.getId()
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
            userId = userRepository.findByUsername(authentication.getName())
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
