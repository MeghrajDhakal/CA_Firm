package com.dbhattarai.firm.portal;

import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for portal tasks and client records under {@code /api/portal/**}.
 */
@RestController
@RequestMapping("/api/portal")
public class TaskController {

    private final TaskService taskService;

    public TaskController(TaskService taskService) {
        this.taskService = taskService;
    }

    @GetMapping("/tasks")
    public ResponseEntity<List<?>> getTasks(Authentication authentication) {
        return ResponseEntity.ok(taskService.getTasksForCurrentUser(authentication));
    }

    @GetMapping("/tasks/{id}")
    public ResponseEntity<Object> getTask(@PathVariable Long id, Authentication authentication) {
        return ResponseEntity.ok(taskService.getTaskByIdForCurrentUser(id, authentication));
    }

    @PostMapping("/tasks")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<AdminTaskDto> createTask(@Valid @RequestBody CreateTaskRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(taskService.createTask(request));
    }

    @PatchMapping("/tasks/{id}/status")
    public ResponseEntity<Object> updateTaskStatus(
        @PathVariable Long id,
        @Valid @RequestBody UpdateTaskStatusRequest request,
        Authentication authentication
    ) {
        return ResponseEntity.ok(taskService.updateTaskStatus(id, request, authentication));
    }

    @GetMapping("/clients")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<ClientDto>> getClients() {
        return ResponseEntity.ok(taskService.getAllClients());
    }

    @PostMapping("/clients")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ClientDto> createClient(@Valid @RequestBody CreateClientRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(taskService.createClient(request));
    }
}
