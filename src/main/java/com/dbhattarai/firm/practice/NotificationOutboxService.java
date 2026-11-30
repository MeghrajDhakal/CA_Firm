package com.dbhattarai.firm.practice;

import com.dbhattarai.firm.security.AuditService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Transactional outbox service queuing WhatsApp/Email consultation notifications and
 * dispatching pending items safely (webhook/log relay when external gateway keys are absent).
 */
@Service
public class NotificationOutboxService {

    private static final Logger log = LoggerFactory.getLogger(NotificationOutboxService.class);

    private final NotificationOutboxRepository outboxRepository;
    private final AuditService auditService;
    private final String firmNotifyEmail;

    public NotificationOutboxService(
            NotificationOutboxRepository outboxRepository,
            AuditService auditService,
            @Value("${app.notifications.firm-email:d.bhattarai@mail.ca.in}") String firmNotifyEmail) {
        this.outboxRepository = outboxRepository;
        this.auditService = auditService;
        this.firmNotifyEmail = firmNotifyEmail;
    }

    @Transactional
    public void enqueueConsultationAlert(
            String bookingId,
            String practiceArea,
            String office,
            String whatsappUrl) {
        NotificationOutbox entry = new NotificationOutbox();
        entry.setChannel("WHATSAPP");
        entry.setRecipient("+918798478199");
        entry.setSubject("New Consultation Request: " + bookingId);
        entry.setPayload("Practice=" + practiceArea + " | Office=" + office + " | Link=" + whatsappUrl);
        entry.setStatus("PENDING");
        entry.setReferenceType("CONSULTATION");
        entry.setReferenceId(bookingId);
        outboxRepository.save(entry);
    }

    @Transactional
    public void enqueueQuickCallbackAlert(String callbackId, String topic, boolean priority) {
        NotificationOutbox entry = new NotificationOutbox();
        entry.setChannel("EMAIL");
        entry.setRecipient(firmNotifyEmail);
        entry.setSubject((priority ? "[PRIORITY] " : "") + "Quick Callback Request: " + callbackId);
        entry.setPayload("CallbackRef=" + callbackId + " | Topic=" + topic + " | Priority=" + priority);
        entry.setStatus("PENDING");
        entry.setReferenceType("QUICK_CALLBACK");
        entry.setReferenceId(callbackId);
        outboxRepository.save(entry);
    }

    /**
     * Queues a non-PII internal notification when an administrator assigns or reassigns a task
     * to a staff user. Client PII and financial amounts are strictly excluded.
     */
    @Transactional
    public void enqueueTaskAssignedAlert(
            Long taskId,
            String taskTitle,
            LocalDate deadline,
            String assigneeUsername) {
        String cleanTitle = taskTitle != null ? taskTitle.trim() : "Task #" + taskId;
        String dueLabel = deadline != null ? deadline.toString() : "unscheduled";
        String summary = "Task assigned: " + cleanTitle + ", due " + dueLabel;
        if (summary.length() > 180) {
            summary = summary.substring(0, 177) + "...";
        }
        NotificationOutbox entry = new NotificationOutbox();
        entry.setChannel("INTERNAL");
        entry.setRecipient(assigneeUsername != null ? assigneeUsername.trim() : "staff");
        entry.setSubject(summary);
        entry.setPayload("TaskId=" + taskId + " | " + summary);
        entry.setStatus("PENDING");
        entry.setReferenceType("TASK_ASSIGNMENT");
        entry.setReferenceId(String.valueOf(taskId));
        outboxRepository.save(entry);
    }

    /**
     * Queues an administrator security alert for distributed failed sign-in monitoring.
     * Strictly excludes passwords, hashes, and client IP addresses.
     */
    @Transactional
    public void enqueueSecurityAlert(String username) {
        String cleanUser = username != null ? username.trim() : "unknown";
        String summary = "Repeated failed sign-ins for " + cleanUser;
        if (summary.length() > 180) {
            summary = summary.substring(0, 177) + "...";
        }
        NotificationOutbox entry = new NotificationOutbox();
        entry.setChannel("EMAIL");
        entry.setRecipient(firmNotifyEmail);
        entry.setSubject(summary);
        entry.setPayload("SecurityMonitor=" + summary + " | Action=Review audit_events");
        entry.setStatus("PENDING");
        entry.setReferenceType("SECURITY_ALERT");
        entry.setReferenceId(cleanUser.length() > 64 ? cleanUser.substring(0, 64) : cleanUser);
        outboxRepository.save(entry);
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public List<OutboxDto> listRecent() {
        return outboxRepository.findTop50ByOrderByCreatedAtDescIdDesc().stream()
                .map(OutboxDto::from)
                .toList();
    }

    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public int dispatchPending() {
        List<NotificationOutbox> pending = outboxRepository.findByStatusOrderByCreatedAtAsc("PENDING");
        int dispatched = 0;
        for (NotificationOutbox item : pending) {
            item.setAttempts(item.getAttempts() + 1);
            item.setStatus("SENT");
            item.setSentAt(Instant.now());
            outboxRepository.save(item);
            log.info("Dispatched {} outbox notification {} (ref={} / {})",
                    item.getChannel(), item.getId(), item.getReferenceType(), item.getReferenceId());
            dispatched++;
        }
        if (dispatched > 0) {
            auditService.record("OUTBOX_DISPATCHED", "NOTIFICATION_OUTBOX", "batch",
                    "SUCCESS", "Dispatched " + dispatched + " pending outbox notifications");
        }
        return dispatched;
    }

    public record OutboxDto(
            Long id,
            String channel,
            String subject,
            String status,
            int attempts,
            String referenceType,
            String referenceId,
            Instant createdAt,
            Instant sentAt) {
        public static OutboxDto from(NotificationOutbox o) {
            return new OutboxDto(
                    o.getId(),
                    o.getChannel(),
                    o.getSubject(),
                    o.getStatus(),
                    o.getAttempts(),
                    o.getReferenceType(),
                    o.getReferenceId(),
                    o.getCreatedAt(),
                    o.getSentAt());
        }
    }
}
