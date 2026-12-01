package com.dbhattarai.firm.config;

import com.dbhattarai.firm.billing.Invoice;
import com.dbhattarai.firm.billing.InvoiceRepository;
import com.dbhattarai.firm.billing.InvoiceStatus;
import com.dbhattarai.firm.portal.BillingStatus;
import com.dbhattarai.firm.portal.Client;
import com.dbhattarai.firm.portal.ClientRepository;
import com.dbhattarai.firm.portal.Task;
import com.dbhattarai.firm.portal.TaskRepository;
import com.dbhattarai.firm.portal.TaskStatus;
import com.dbhattarai.firm.portal.User;
import com.dbhattarai.firm.portal.UserRepository;
import com.dbhattarai.firm.practice.DocumentVaultService;
import com.dbhattarai.firm.practice.Engagement;
import com.dbhattarai.firm.practice.EngagementRepository;
import com.dbhattarai.firm.practice.EngagementStatus;
import com.dbhattarai.firm.practice.PracticeAreaCode;
import com.dbhattarai.firm.security.AuditService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Base64;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Idempotent portfolio demo data seeder enabled ONLY when {@code app.demo-seed.enabled=true}
 * ({@code APP_DEMO_SEED_ENABLED=true}). Populates realistic fictional Northeast India clients,
 * open-pool and assigned tasks, engagements, GST invoices, and a sample encrypted vault PDF
 * when the {@code clients} table is empty.
 */
@Component
@ConditionalOnProperty(name = "app.demo-seed.enabled", havingValue = "true")
@Order(20)
public class DemoPortfolioSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoPortfolioSeeder.class);
    private static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");

    private final ClientRepository clientRepository;
    private final UserRepository userRepository;
    private final TaskRepository taskRepository;
    private final EngagementRepository engagementRepository;
    private final InvoiceRepository invoiceRepository;
    private final DocumentVaultService documentVaultService;
    private final AuditService auditService;
    private final PasswordEncoder passwordEncoder;

    public DemoPortfolioSeeder(
            ClientRepository clientRepository,
            UserRepository userRepository,
            TaskRepository taskRepository,
            EngagementRepository engagementRepository,
            InvoiceRepository invoiceRepository,
            DocumentVaultService documentVaultService,
            AuditService auditService,
            PasswordEncoder passwordEncoder) {
        this.clientRepository = clientRepository;
        this.userRepository = userRepository;
        this.taskRepository = taskRepository;
        this.engagementRepository = engagementRepository;
        this.invoiceRepository = invoiceRepository;
        this.documentVaultService = documentVaultService;
        this.auditService = auditService;
        this.passwordEncoder = passwordEncoder;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (clientRepository.count() > 0) {
            return;
        }

        User admin = userRepository.findAll().stream()
                .filter(u -> "ROLE_ADMIN".equals(u.getRole()))
                .findFirst()
                .orElse(null);

        byte[] randBytes = new byte[18];
        new SecureRandom().nextBytes(randBytes);
        String randomStaffPassword = Base64.getUrlEncoder().withoutPadding().encodeToString(randBytes);

        User associate = userRepository.findByUsernameIgnoreCase("ananya.das")
                .orElseGet(() -> {
                    User emp = new User(
                            "ananya.das",
                            passwordEncoder.encode(randomStaffPassword),
                            "CA Ananya Das (Senior Associate)",
                            "ROLE_EMPLOYEE",
                            true);
                    emp.setMustChangePassword(true);
                    emp.setTempPasswordExpiresAt(Instant.now().plus(Duration.ofHours(24)));
                    emp.setMfaEnrollmentExpiresAt(Instant.now().plus(Duration.ofHours(24)));
                    return userRepository.save(emp);
                });

        User defaultAssignee = admin != null ? admin : associate;
        LocalDate today = LocalDate.now(IST_ZONE);

        // 1. Fictional demo clients (Guwahati & Naharlagun chambers)
        Client c1 = new Client(
                "Brahmaputra Tea Estates Pvt Ltd",
                "AABCB4102F",
                "18AABCB4102F1Z5",
                "+91 98640 10101",
                "finance@brahmaputratea.example",
                "guwahati");
        c1.setConstitution("Private Limited");
        c1.setStateJurisdiction("Assam (18)");
        c1.setAuthorizedSignatory("Rituraj Phukan");
        c1 = clientRepository.save(c1);

        Client c2 = new Client(
                "Arunachal Hydro & Civil Infra LLP",
                "AAEFA7820M",
                "12AAEFA7820M1Z2",
                "+91 94360 20202",
                "accounts@arunachalinfra.example",
                "naharlagun");
        c2.setConstitution("LLP");
        c2.setStateJurisdiction("Arunachal Pradesh (12)");
        c2.setAuthorizedSignatory("Tashiering Dorjee");
        c2 = clientRepository.save(c2);

        Client c3 = new Client(
                "Kamakhya Medico & Surgical Distributors",
                "ABCPK8819D",
                "18ABCPK8819D1Z9",
                "+91 98640 30303",
                "gst@kamakhyamedico.example",
                "guwahati");
        c3.setConstitution("Proprietorship");
        c3.setStateJurisdiction("Assam (18)");
        c3 = clientRepository.save(c3);

        Client c4 = new Client(
                "Kaziranga Eco Hospitality Pvt Ltd",
                "AADCK5501N",
                "18AADCK5501N1Z4",
                "+91 97060 40404",
                "audit@kazirangaeco.example",
                "guwahati");
        c4.setConstitution("Private Limited");
        c4.setStateJurisdiction("Assam (18)");
        c4 = clientRepository.save(c4);

        // 2. Open-pool tasks (unassigned) + assigned tasks
        Task pool1 = buildTask(
                "GSTR-3B & GSTR-2B ITC Reconciliation (Monthly)",
                "Verify GSTR-2B supplier mismatches before 20th IST filing.",
                TaskStatus.PENDING,
                today.plusDays(6),
                c3,
                null,
                new BigDecimal("8500.00"),
                BillingStatus.UNBILLED);
        taskRepository.save(pool1);

        Task pool2 = buildTask(
                "TDS Return Form 26Q Quarterly Verification",
                "Reconcile Challan 281 contractor deductions u/s 194C & 194J.",
                TaskStatus.PENDING,
                today.plusDays(10),
                c2,
                null,
                new BigDecimal("12000.00"),
                BillingStatus.UNBILLED);
        taskRepository.save(pool2);

        Task assigned1 = buildTask(
                "Section 44AB Tax Audit — Form 3CD Draft Schedules",
                "Clause-by-clause verification of depreciation & Sec 43B MSME payables.",
                TaskStatus.IN_PROGRESS,
                today.plusDays(14),
                c1,
                associate,
                new BigDecimal("45000.00"),
                BillingStatus.INVOICED);
        assigned1.setInvoiceNumber("DBC/2026-27/001");
        assigned1 = taskRepository.save(assigned1);

        Task completed1 = buildTask(
                "MCA V3 Annual Filing (AOC-4 & MGT-7)",
                "Board report review and XBRL financial statements certification.",
                TaskStatus.COMPLETED,
                today.minusDays(5),
                c4,
                defaultAssignee,
                new BigDecimal("25000.00"),
                BillingStatus.PAID);
        completed1.setInvoiceNumber("DBC/2026-27/002");
        completed1 = taskRepository.save(completed1);

        // 3. Statutory Engagements
        Engagement eng1 = new Engagement();
        eng1.setClient(c1);
        eng1.setTitle("Statutory & Tax Audit u/s 44AB (Form 3CA-3CD)");
        eng1.setPracticeArea(PracticeAreaCode.TAX_AUDIT_44AB);
        eng1.setFiscalYear("FY 2025-26");
        eng1.setAssessmentYear("AY 2026-27");
        eng1.setStatus(EngagementStatus.IN_PREP);
        eng1.setDueDate(today.plusDays(20));
        eng1.setAssignedTo(associate);
        eng1.setPartner(admin);
        eng1.setNotes("Awaiting final signed inventory valuation certificate before ICAI UDIN generation.");
        engagementRepository.save(eng1);

        Engagement eng2 = new Engagement();
        eng2.setClient(c2);
        eng2.setTitle("Annual GST Reconciliation (GSTR-9 & GSTR-9C)");
        eng2.setPracticeArea(PracticeAreaCode.GST);
        eng2.setFiscalYear("FY 2025-26");
        eng2.setAssessmentYear("AY 2026-27");
        eng2.setStatus(EngagementStatus.PARTNER_REVIEW);
        eng2.setDueDate(today.plusDays(30));
        eng2.setAssignedTo(defaultAssignee);
        eng2.setPartner(admin);
        eng2.setNotes(" Naharlagun branch workpapers verified against audited trial balance.");
        engagementRepository.save(eng2);

        // 4. Sample GST Invoices (18% GST)
        Invoice inv1 = new Invoice();
        inv1.setInvoiceNumber("DBC/2026-27/001");
        inv1.setClient(c1);
        inv1.setTask(assigned1);
        inv1.setIssueDate(today.minusDays(3));
        inv1.setDueDate(today.plusDays(12));
        inv1.setSubtotal(new BigDecimal("45000.00"));
        inv1.setGstRate(new BigDecimal("18.00"));
        inv1.setGstAmount(new BigDecimal("8100.00"));
        inv1.setTotalAmount(new BigDecimal("53100.00"));
        inv1.setStatus(InvoiceStatus.ISSUED);
        inv1.setNotes(" Interim Tax Audit retainer fee (SAC 998221).");
        inv1.setCreatedBy(defaultAssignee);
        invoiceRepository.save(inv1);

        Invoice inv2 = new Invoice();
        inv2.setInvoiceNumber("DBC/2026-27/002");
        inv2.setClient(c4);
        inv2.setTask(completed1);
        inv2.setIssueDate(today.minusDays(15));
        inv2.setDueDate(today.minusDays(2));
        inv2.setSubtotal(new BigDecimal("25000.00"));
        inv2.setGstRate(new BigDecimal("18.00"));
        inv2.setGstAmount(new BigDecimal("4500.00"));
        inv2.setTotalAmount(new BigDecimal("29500.00"));
        inv2.setStatus(InvoiceStatus.PAID);
        inv2.setNotes("Annual ROC AOC-4 & MGT-7 filing fee — settled via NEFT.");
        inv2.setCreatedBy(defaultAssignee);
        invoiceRepository.save(inv2);

        // 5. Sample AES-256-GCM Encrypted Vault Workpaper PDF
        byte[] demoPdf = ("%PDF-1.4\n1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n"
                + "% Demo Statutory Workpaper Summary (Sec 44AA Vault)\n%%EOF\n")
                .getBytes(StandardCharsets.US_ASCII);
        documentVaultService.storeSystemDrillDocument(
                c1.getId(),
                defaultAssignee.getId(),
                "brahmaputra-tea-form3cd-workpaper.pdf",
                "application/pdf",
                demoPdf);

        auditService.recordAs(
                "system-demo-seed",
                "SYSTEM",
                "DEMO_PORTFOLIO_SEEDED",
                "SYSTEM",
                "initial",
                "SUCCESS",
                "Seeded fictional portfolio demo clients, tasks, engagements, invoices, and vault PDF");

        log.info("Seeded portfolio demo data (4 clients, 4 tasks, 2 engagements, 2 invoices, 1 vault PDF).");
    }

    private static Task buildTask(
            String title,
            String description,
            TaskStatus status,
            LocalDate deadline,
            Client client,
            User assignee,
            BigDecimal amount,
            BillingStatus billingStatus) {
        Task task = new Task();
        task.setTitle(title);
        task.setDescription(description);
        task.setStatus(status);
        task.setDeadline(deadline);
        task.setClient(client);
        task.setAssignedTo(assignee);
        task.setAmount(amount);
        task.setBillingStatus(billingStatus);
        return task;
    }
}
