package com.dbhattarai.firm.publicsite.service;

import com.dbhattarai.firm.practice.NotificationOutboxService;
import com.dbhattarai.firm.publicsite.dto.BookConsultationRequest;
import com.dbhattarai.firm.publicsite.dto.BookConsultationResponse;
import com.dbhattarai.firm.publicsite.dto.BookingDto;
import com.dbhattarai.firm.publicsite.dto.CallbackDto;
import com.dbhattarai.firm.publicsite.dto.InquiriesResponse;
import com.dbhattarai.firm.publicsite.dto.OfficeHubOptionDto;
import com.dbhattarai.firm.publicsite.dto.PracticeAreaDto;
import com.dbhattarai.firm.publicsite.dto.PracticeAreasResponse;
import com.dbhattarai.firm.publicsite.dto.QuickCallbackRequest;
import com.dbhattarai.firm.publicsite.dto.QuickCallbackResponse;
import com.dbhattarai.firm.publicsite.entity.Consultation;
import com.dbhattarai.firm.publicsite.entity.QuickCallback;
import com.dbhattarai.firm.publicsite.repository.ConsultationRepository;
import com.dbhattarai.firm.publicsite.repository.QuickCallbackRepository;
import com.dbhattarai.firm.security.AuditService;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Domain service handling consultation booking validation, sanitization,
 * WhatsApp link construction, callback queueing, and admin inquiry retrieval.
 */
@Service
public class ConsultationService {

    public static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");
    private static final String TARGET_WHATSAPP_PHONE = "918798478199";
    private static final Pattern CONTROL_AND_ANGLE_PATTERN =
            Pattern.compile("[\\u0000-\\u001F\\u007F<>]");
    private static final Pattern PHONE_CHAR_PATTERN =
            Pattern.compile("^[+0-9\\s\\-()]{8,25}$");

    private static final List<PracticeAreaDto> PRACTICE_AREAS = List.of(
            new PracticeAreaDto("income_tax", "Income Tax Advisory", "IT"),
            new PracticeAreaDto("gst", "GST & Indirect Tax", "GST"),
            new PracticeAreaDto("accounting", "Accounting & Payroll", "ACC"),
            new PracticeAreaDto("audit", "Statutory & Tax Audit", "AUD"),
            new PracticeAreaDto("company_llp", "ROC & Corporate Law", "ROC"),
            new PracticeAreaDto("advisory", "Strategic Business Advisory", "ADV"));

    private static final List<OfficeHubOptionDto> OFFICE_HUBS = List.of(
            new OfficeHubOptionDto("guwahati", "Guwahati Office (Assam)"),
            new OfficeHubOptionDto("naharlagun", "Naharlagun Office (Arunachal Pradesh)"),
            new OfficeHubOptionDto("virtual", "Virtual / Telephone Consultation"));

    private static final Set<String> ALLOWED_PRACTICE_AREAS = Set.of(
            "income_tax",
            "gst",
            "accounting",
            "audit",
            "company_llp",
            "advisory",
            "Income Tax Advisory",
            "GST Filing & Audit",
            "GST & Indirect Tax",
            "Accounting & MIS",
            "Accounting & Payroll",
            "Audit & Assurance",
            "Statutory & Tax Audit",
            "Company / LLP Setup",
            "ROC & Corporate Law",
            "Business Advisory",
            "Strategic Business Advisory");

    private static final Set<String> ALLOWED_OFFICES = Set.of(
            "guwahati",
            "naharlagun",
            "virtual",
            "Guwahati Office (Assam)",
            "Naharlagun Office (Arunachal Pradesh)",
            "Virtual / Telephone Consultation",
            "Virtual Video Conference (Pan-India)");

    private static final Set<String> ALLOWED_MODES = Set.of(
            "in_person",
            "telephonic",
            "video",
            "In-Person at Office",
            "Direct Phone Call",
            "Google Meet / Zoom Virtual");

    private final ConsultationRepository consultationRepository;
    private final QuickCallbackRepository quickCallbackRepository;
    private final AuditService auditService;
    private final NotificationOutboxService notificationOutboxService;
    private final Clock clock;
    private final SecureRandom secureRandom = new SecureRandom();
    private final AtomicLong callbackCounter = new AtomicLong(0);

    @Autowired
    public ConsultationService(
            ConsultationRepository consultationRepository,
            QuickCallbackRepository quickCallbackRepository,
            AuditService auditService,
            NotificationOutboxService notificationOutboxService) {
        this(
                consultationRepository,
                quickCallbackRepository,
                auditService,
                notificationOutboxService,
                Clock.system(IST_ZONE));
    }

    public ConsultationService(
            ConsultationRepository consultationRepository,
            QuickCallbackRepository quickCallbackRepository,
            AuditService auditService,
            NotificationOutboxService notificationOutboxService,
            Clock clock) {
        this.consultationRepository = consultationRepository;
        this.quickCallbackRepository = quickCallbackRepository;
        this.auditService = auditService;
        this.notificationOutboxService = notificationOutboxService;
        this.clock = clock;
    }

    public PracticeAreasResponse getPracticeAreas() {
        return new PracticeAreasResponse(true, PRACTICE_AREAS, OFFICE_HUBS);
    }

    @Transactional
    public BookConsultationResponse bookConsultation(BookConsultationRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Consultation request payload is required.");
        }

        String clientName = sanitizeText(request.clientName(), 100);
        String clientPhone = sanitizeText(request.clientPhone(), 25);
        if (clientName.length() < 2 || !isValidPhone(clientPhone)) {
            throw new IllegalArgumentException("Valid client name and contact phone are required.");
        }

        String practiceArea = resolveAllowedOrDefault(
                request.practiceArea(), "Income Tax Advisory", ALLOWED_PRACTICE_AREAS, 80, "practiceArea");
        String office = resolveAllowedOrDefault(
                request.office(), "Guwahati Office (Assam)", ALLOWED_OFFICES, 80, "office");
        String mode = resolveAllowedOrDefault(
                request.mode(), "In-Person at Office", ALLOWED_MODES, 60, "mode");
        String notes = sanitizeText(request.notes(), 800);

        int istYear = ZonedDateTime.now(clock).withZoneSameInstant(IST_ZONE).getYear();
        String bookingId = generateUniqueBookingId(istYear);
        Instant now = Instant.now(clock);
        String whatsappUrl = buildWhatsAppUrl(
                bookingId, clientName, clientPhone, practiceArea, office, mode, notes);

        Consultation entity = new Consultation();
        entity.setBookingId(bookingId);
        entity.setClientName(clientName);
        entity.setClientPhone(clientPhone);
        entity.setPracticeArea(practiceArea);
        entity.setOffice(office);
        entity.setMode(mode);
        entity.setNotes(notes);
        entity.setWhatsappUrl(whatsappUrl);
        entity.setStatus("NEW");
        entity.setCreatedAt(now);
        Consultation saved = consultationRepository.save(entity);
        if (notificationOutboxService != null) {
            notificationOutboxService.enqueueConsultationAlert(
                    saved.getBookingId(), practiceArea, office, whatsappUrl);
        }

        return new BookConsultationResponse(
                true,
                "Consultation request registered successfully.",
                toBookingDto(saved));
    }

    @Transactional
    public QuickCallbackResponse requestQuickCallback(QuickCallbackRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Callback request payload is required.");
        }

        String name = sanitizeText(request.name(), 80);
        String phone = sanitizeText(request.phone(), 25);
        if (name.length() < 2 || !isValidPhone(phone)) {
            throw new IllegalArgumentException("Valid name and phone are required for callback.");
        }

        String topic = sanitizeText(request.topic(), 80);
        if (topic.isEmpty()) {
            topic = "General Inquiry";
        }
        boolean isPriority = parsePriorityFlag(request.isPriority());

        Instant now = Instant.now(clock);
        String callbackId = generateUniqueCallbackId(now);

        QuickCallback entity = new QuickCallback();
        entity.setId(callbackId);
        entity.setName(name);
        entity.setPhone(phone);
        entity.setTopic(topic);
        entity.setPriority(isPriority);
        entity.setStatus("queued");
        entity.setCreatedAt(now);
        QuickCallback saved = quickCallbackRepository.save(entity);
        if (notificationOutboxService != null) {
            notificationOutboxService.enqueueQuickCallbackAlert(
                    saved.getId(), topic, isPriority);
        }

        return new QuickCallbackResponse(
                true,
                "Priority callback queued. An associate will call you shortly.",
                toCallbackDto(saved));
    }

    @Transactional(readOnly = true)
    public InquiriesResponse getInquiries() {
        long consultationsCount = consultationRepository.count();
        long callbacksCount = quickCallbackRepository.count();
        List<BookingDto> recentConsultations = consultationRepository
                .findTop10ByOrderByCreatedAtDesc()
                .stream()
                .map(this::toBookingDto)
                .toList();
        List<CallbackDto> recentCallbacks = quickCallbackRepository
                .findTop10ByOrderByCreatedAtDesc()
                .stream()
                .map(this::toCallbackDto)
                .toList();

        if (auditService != null) {
            auditService.record(
                    "INQUIRIES_VIEWED",
                    "CONSULTATION_INQUIRIES",
                    "recent",
                    "SUCCESS",
                    "Viewed recent consultations and quick callbacks");
        }

        return new InquiriesResponse(
                true,
                consultationsCount,
                callbacksCount,
                recentConsultations,
                recentCallbacks);
    }

    private String sanitizeText(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        String cleaned = CONTROL_AND_ANGLE_PATTERN.matcher(value).replaceAll("").trim();
        if (cleaned.length() > maxLength) {
            return cleaned.substring(0, maxLength);
        }
        return cleaned;
    }

    private boolean isValidPhone(String phone) {
        if (phone == null || phone.length() < 8 || phone.length() > 25) {
            return false;
        }
        if (!PHONE_CHAR_PATTERN.matcher(phone).matches()) {
            return false;
        }
        int digitCount = 0;
        for (int i = 0; i < phone.length(); i++) {
            char ch = phone.charAt(i);
            if (ch >= '0' && ch <= '9') {
                digitCount++;
            }
        }
        return digitCount >= 8;
    }

    private String resolveAllowedOrDefault(
            String rawValue,
            String defaultValue,
            Set<String> allowedValues,
            int maxLength,
            String fieldName) {
        String clean = sanitizeText(rawValue, maxLength);
        if (clean.isEmpty()) {
            return defaultValue;
        }
        for (String allowed : allowedValues) {
            if (allowed.equalsIgnoreCase(clean)) {
                return clean;
            }
        }
        throw new IllegalArgumentException("Invalid value for " + fieldName + ".");
    }

    private boolean parsePriorityFlag(Object raw) {
        if (raw == null) {
            return false;
        }
        if (raw instanceof Boolean boolVal) {
            return boolVal;
        }
        if (raw instanceof String strVal) {
            String trimmed = strVal.trim();
            if ("true".equalsIgnoreCase(trimmed)) {
                return true;
            }
            if ("false".equalsIgnoreCase(trimmed) || trimmed.isEmpty()) {
                return false;
            }
            throw new IllegalArgumentException("isPriority must be a boolean value.");
        }
        throw new IllegalArgumentException("isPriority must be a boolean value.");
    }

    private String generateUniqueBookingId(int year) {
        for (int attempt = 0; attempt < 25; attempt++) {
            int code = 1000 + secureRandom.nextInt(9000);
            String candidate = "DBC-" + year + "-" + code;
            if (!consultationRepository.existsByBookingId(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Unable to allocate unique consultation booking reference.");
    }

    private String generateUniqueCallbackId(Instant now) {
        long seq = callbackCounter.incrementAndGet();
        int rand = secureRandom.nextInt(1_000_000);
        return String.format("CB-%d-%06d-%d", now.toEpochMilli(), rand, seq);
    }

    private String buildWhatsAppUrl(
            String bookingId,
            String clientName,
            String clientPhone,
            String practiceArea,
            String office,
            String mode,
            String notes) {
        List<String> lines = new ArrayList<>();
        lines.add("*New Consultation Request - D Bhattarai & Co*");
        lines.add("----------------------------------------");
        lines.add("*Booking Ref:* " + bookingId);
        lines.add("*Client / Entity:* " + clientName);
        lines.add("*Contact Phone:* " + clientPhone);
        lines.add("*Practice Area:* " + practiceArea);
        lines.add("*Preferred Office Hub:* " + office);
        lines.add("*Consultation Mode:* " + mode);
        if (notes != null && !notes.isEmpty()) {
            lines.add("*Requirement Details:* " + notes);
        }
        lines.add("----------------------------------------");
        lines.add("Hello D Bhattarai & Co, I would like to schedule a consultation with these details. Please confirm availability.");

        String encodedText = URLEncoder.encode(String.join("\n", lines), StandardCharsets.UTF_8);
        return "https://wa.me/" + TARGET_WHATSAPP_PHONE + "?text=" + encodedText;
    }

    private BookingDto toBookingDto(Consultation entity) {
        return new BookingDto(
                entity.getBookingId(),
                entity.getClientName(),
                entity.getClientPhone(),
                entity.getPracticeArea(),
                entity.getOffice(),
                entity.getMode(),
                entity.getNotes() != null ? entity.getNotes() : "",
                entity.getWhatsappUrl(),
                entity.getCreatedAt().toString());
    }

    private CallbackDto toCallbackDto(QuickCallback entity) {
        return new CallbackDto(
                entity.getId(),
                entity.getName(),
                entity.getPhone(),
                entity.getTopic(),
                entity.isPriority(),
                entity.getCreatedAt().toString(),
                entity.getStatus());
    }
}
