package com.dbhattarai.firm.billing;

import com.dbhattarai.firm.portal.BillingStatus;
import com.dbhattarai.firm.portal.Client;
import com.dbhattarai.firm.portal.ClientRepository;
import com.dbhattarai.firm.portal.ResourceNotFoundException;
import com.dbhattarai.firm.portal.Task;
import com.dbhattarai.firm.portal.TaskRepository;
import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import com.dbhattarai.firm.security.AuditService;
import com.dbhattarai.firm.security.FirmUserDetails;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Service handling invoice creation, BigDecimal GST calculations, and linked task billing updates.
 */
@Service
public class InvoiceService {

    private static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");
    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");
    private static final BigDecimal DEFAULT_GST_RATE = new BigDecimal("18.00");
    private static final BigDecimal MAX_SUBTOTAL = new BigDecimal("9999999999.99");
    private static final BigDecimal MAX_GST_RATE = new BigDecimal("100.00");

    private final InvoiceRepository invoiceRepository;
    private final ClientRepository clientRepository;
    private final TaskRepository taskRepository;
    private final UserRepository userRepository;
    private final AuditService auditService;

    public InvoiceService(
        InvoiceRepository invoiceRepository,
        ClientRepository clientRepository,
        TaskRepository taskRepository,
        UserRepository userRepository,
        AuditService auditService
    ) {
        this.invoiceRepository = invoiceRepository;
        this.clientRepository = clientRepository;
        this.taskRepository = taskRepository;
        this.userRepository = userRepository;
        this.auditService = auditService;
    }

    /**
     * Lists all invoices ordered newest-first.
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public List<InvoiceDto> getAllInvoices() {
        return invoiceRepository.findAllByOrderByCreatedAtDescIdDesc().stream()
            .map(InvoiceDto::from)
            .toList();
    }

    /**
     * Retrieves a single invoice DTO by ID.
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public InvoiceDto getInvoiceById(Long invoiceId) {
        return InvoiceDto.from(getInvoiceEntity(invoiceId));
    }

    /**
     * Retrieves a single hydrated {@link Invoice} entity by ID.
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional(readOnly = true)
    public Invoice getInvoiceEntity(Long invoiceId) {
        return invoiceRepository.findWithDetailsById(invoiceId)
            .orElseThrow(() -> new ResourceNotFoundException("Invoice not found: " + invoiceId));
    }

    /**
     * Resolves the authenticated {@link User} when present in {@code users} and creates an invoice.
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public InvoiceDto createInvoice(CreateInvoiceRequest request, Authentication authentication) {
        User createdBy = resolveAuthenticatedUser(authentication);
        return createInvoice(request, createdBy);
    }

    /**
     * Creates an invoice using exact {@link BigDecimal} arithmetic ({@link RoundingMode#HALF_UP}),
     * and marks any linked {@link Task} as {@link BillingStatus#INVOICED}.
     */
    @PreAuthorize("hasRole('ADMIN')")
    @Transactional
    public InvoiceDto createInvoice(CreateInvoiceRequest request, User createdBy) {
        if (request == null) {
            throw new IllegalArgumentException("Invoice request body is required");
        }

        Task linkedTask = null;
        if (request.taskId() != null) {
            linkedTask = taskRepository.findWithDetailsById(request.taskId())
                .orElseThrow(() -> new ResourceNotFoundException("Task not found: " + request.taskId()));
        }

        Client client = resolveClient(request.clientId(), linkedTask);

        BigDecimal rawSubtotal = request.subtotal();
        if (rawSubtotal == null && linkedTask != null) {
            rawSubtotal = linkedTask.getAmount();
        }
        if (rawSubtotal == null) {
            throw new IllegalArgumentException("Subtotal is required");
        }
        if (rawSubtotal.compareTo(BigDecimal.ZERO) < 0 || rawSubtotal.compareTo(MAX_SUBTOTAL) > 0) {
            throw new IllegalArgumentException("Subtotal must be between 0.00 and 9999999999.99");
        }

        BigDecimal rawGstRate = request.gstRate() != null ? request.gstRate() : DEFAULT_GST_RATE;
        if (rawGstRate.compareTo(BigDecimal.ZERO) < 0 || rawGstRate.compareTo(MAX_GST_RATE) > 0) {
            throw new IllegalArgumentException("GST rate must be between 0.00 and 100.00");
        }

        BigDecimal subtotal = rawSubtotal.setScale(2, RoundingMode.HALF_UP);
        BigDecimal gstRate = rawGstRate.setScale(2, RoundingMode.HALF_UP);
        BigDecimal gstAmount = subtotal
            .multiply(gstRate)
            .divide(ONE_HUNDRED, 2, RoundingMode.HALF_UP);
        BigDecimal totalAmount = subtotal.add(gstAmount).setScale(2, RoundingMode.HALF_UP);

        if (totalAmount.compareTo(MAX_SUBTOTAL) > 0) {
            throw new IllegalArgumentException("Total invoice amount exceeds column capacity");
        }

        LocalDate issueDate = request.issueDate() != null
            ? request.issueDate()
            : LocalDate.now(IST_ZONE);
        LocalDate dueDate = request.dueDate();
        if (dueDate != null && dueDate.isBefore(issueDate)) {
            throw new IllegalArgumentException("Due date cannot be before issue date");
        }

        String invoiceNumber = resolveInvoiceNumber(request.invoiceNumber(), issueDate);
        String cleanNotes = sanitizeOptional(request.notes(), true);
        if (cleanNotes != null && cleanNotes.length() > 500) {
            throw new IllegalArgumentException("Notes must not exceed 500 characters");
        }

        User managedCreator = null;
        if (createdBy != null) {
            if (createdBy.getId() != null) {
                managedCreator = userRepository.findById(createdBy.getId()).orElse(null);
            } else if (createdBy.getUsername() != null && !createdBy.getUsername().isBlank()) {
                managedCreator = userRepository.findByUsername(createdBy.getUsername()).orElse(null);
            }
        }

        Invoice invoice = new Invoice();
        invoice.setInvoiceNumber(invoiceNumber);
        invoice.setClient(client);
        invoice.setTask(linkedTask);
        invoice.setIssueDate(issueDate);
        invoice.setDueDate(dueDate);
        invoice.setSubtotal(subtotal);
        invoice.setGstRate(gstRate);
        invoice.setGstAmount(gstAmount);
        invoice.setTotalAmount(totalAmount);
        invoice.setStatus(request.status() != null ? request.status() : InvoiceStatus.ISSUED);
        invoice.setNotes(cleanNotes);
        invoice.setCreatedBy(managedCreator);

        Invoice saved = invoiceRepository.save(invoice);

        if (linkedTask != null) {
            linkedTask.setBillingStatus(BillingStatus.INVOICED);
            linkedTask.setInvoiceNumber(saved.getInvoiceNumber());
            taskRepository.save(linkedTask);
        }

        auditService.record(
            "INVOICE_CREATED",
            "INVOICE",
            saved.getInvoiceNumber(),
            "SUCCESS",
            "Created invoice total=" + saved.getTotalAmount()
        );

        return InvoiceDto.from(saved);
    }

    private Client resolveClient(Long clientId, Task linkedTask) {
        if (linkedTask != null) {
            Client taskClient = linkedTask.getClient();
            if (clientId != null && !taskClient.getId().equals(clientId)) {
                throw new IllegalArgumentException(
                    "Task " + linkedTask.getId() + " does not belong to client " + clientId
                );
            }
            return taskClient;
        }
        if (clientId == null) {
            throw new IllegalArgumentException("clientId is required");
        }
        return clientRepository.findById(clientId)
            .orElseThrow(() -> new ResourceNotFoundException("Client not found: " + clientId));
    }

    private String resolveInvoiceNumber(String requestedNumber, LocalDate issueDate) {
        String clean = sanitizeOptional(requestedNumber, false);
        if (clean != null) {
            if (clean.length() > 50) {
                throw new IllegalArgumentException("Invoice number must not exceed 50 characters");
            }
            if (invoiceRepository.existsByInvoiceNumber(clean)) {
                throw new IllegalArgumentException("Invoice number already exists: " + clean);
            }
            return clean;
        }

        long baseSequence = invoiceRepository.count() + 1;
        for (int attempt = 0; attempt < 25; attempt++) {
            String candidate = String.format("INV-%d-%04d", issueDate.getYear(), baseSequence + attempt);
            if (!invoiceRepository.existsByInvoiceNumber(candidate)) {
                return candidate;
            }
        }

        String fallback;
        do {
            String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
            fallback = "INV-" + issueDate.getYear() + "-" + suffix;
        } while (invoiceRepository.existsByInvoiceNumber(fallback));
        return fallback;
    }

    private User resolveAuthenticatedUser(Authentication authentication) {
        if (authentication == null) {
            return null;
        }
        if (authentication.getPrincipal() instanceof FirmUserDetails firmUser && firmUser.getId() != null) {
            return userRepository.findById(firmUser.getId()).orElse(null);
        }
        String username = authentication.getName();
        if (username == null || username.isBlank()) {
            return null;
        }
        return userRepository.findByUsername(username).orElse(null);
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
}
