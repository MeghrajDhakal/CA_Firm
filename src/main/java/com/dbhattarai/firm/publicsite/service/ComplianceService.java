package com.dbhattarai.firm.publicsite.service;

import com.dbhattarai.firm.publicsite.dto.CalendarDayDto;
import com.dbhattarai.firm.publicsite.dto.ComplianceCalendarResponse;
import com.dbhattarai.firm.publicsite.dto.ComplianceDeadlineDto;
import com.dbhattarai.firm.publicsite.dto.ComplianceDeadlinesResponse;
import com.dbhattarai.firm.publicsite.dto.ComplianceRuleDto;
import com.dbhattarai.firm.publicsite.dto.ComplianceRulesResponse;
import com.dbhattarai.firm.publicsite.dto.ImmediateNextDto;
import com.dbhattarai.firm.publicsite.dto.MarkerDto;
import com.dbhattarai.firm.publicsite.dto.RadarCountsDto;
import com.dbhattarai.firm.publicsite.dto.RadarSummaryResponse;
import com.dbhattarai.firm.publicsite.dto.TrancheDto;
import com.dbhattarai.firm.publicsite.dto.UrgencyDto;
import com.dbhattarai.firm.publicsite.entity.ComplianceRule;
import com.dbhattarai.firm.publicsite.repository.ComplianceRuleRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * Domain service for Indian statutory compliance rules, IST deadline calculation,
 * urgency radar classification, and monthly calendar marker generation.
 */
@Service
public class ComplianceService {

    public static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");
    private static final DateTimeFormatter FULL_DUE_FORMAT =
            DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US);
    private static final DateTimeFormatter SHORT_DUE_FORMAT =
            DateTimeFormatter.ofPattern("d MMM", Locale.US);
    private static final TypeReference<List<TrancheDto>> TRANCHE_LIST_TYPE =
            new TypeReference<>() {};
    private static final Map<String, MarkerDto> STATUTORY_MARKERS = buildStatutoryMarkers();

    private final ComplianceRuleRepository ruleRepository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    @Autowired
    public ComplianceService(ComplianceRuleRepository ruleRepository, ObjectMapper objectMapper) {
        this(ruleRepository, objectMapper, Clock.system(IST_ZONE));
    }

    public ComplianceService(
            ComplianceRuleRepository ruleRepository,
            ObjectMapper objectMapper,
            Clock clock) {
        this.ruleRepository = ruleRepository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    private static Map<String, MarkerDto> buildStatutoryMarkers() {
        Map<String, MarkerDto> markers = new LinkedHashMap<>();
        markers.put("TDS", new MarkerDto(7, null, null, "bg-deadline-urgent", "TDS / TCS Due"));
        markers.put("GSTR1", new MarkerDto(11, null, null, "bg-deadline-warning", "GSTR-1 Outward Supplies"));
        markers.put("ADV_TAX", new MarkerDto(
                15, null, List.of(2, 5, 8, 11), "bg-deadline-urgent", "Advance Tax Installment"));
        markers.put("PF_ESI", new MarkerDto(15, null, null, "bg-deadline-warning", "EPF & ESI Monthly Deposit"));
        markers.put("GSTR3B", new MarkerDto(20, null, null, "bg-deadline-urgent", "GSTR-3B Summary Return"));
        markers.put("MCA", new MarkerDto(
                null, List.of(30, 31), null, "bg-compliance-green", "ROC Annual Governance Due"));
        return Collections.unmodifiableMap(markers);
    }

    @Transactional(readOnly = true)
    public ComplianceRulesResponse getRules() {
        List<ComplianceRuleDto> rules = ruleRepository.findAllByOrderBySortOrderAscIdAsc()
                .stream()
                .map(this::toRuleDto)
                .toList();
        return new ComplianceRulesResponse(true, rules, STATUTORY_MARKERS);
    }

    @Transactional(readOnly = true)
    public ComplianceDeadlinesResponse getDeadlines(String refDateStr) {
        ZonedDateTime refZoned = parseReferenceDateTime(refDateStr);
        LocalDate refLocalDate = refZoned.toLocalDate();
        List<ComputedRuleDeadline> computed = computeAllDeadlines(refLocalDate);
        List<ComplianceDeadlineDto> deadlines = computed.stream()
                .map(ComputedRuleDeadline::dto)
                .toList();
        return new ComplianceDeadlinesResponse(true, refZoned.toInstant().toString(), deadlines);
    }

    @Transactional(readOnly = true)
    public RadarSummaryResponse getRadarSummary(String refDateStr) {
        ZonedDateTime refZoned = parseReferenceDateTime(refDateStr);
        LocalDate refLocalDate = refZoned.toLocalDate();
        List<ComputedRuleDeadline> computed = computeAllDeadlines(refLocalDate);

        int critical = 0;
        int upcoming = 0;
        int open = 0;
        for (ComputedRuleDeadline item : computed) {
            switch (item.dto().urgency().category()) {
                case "critical" -> critical++;
                case "upcoming" -> upcoming++;
                default -> open++;
            }
        }

        ComputedRuleDeadline immediate = computed.stream()
                .min(Comparator.comparingLong(c -> c.dto().urgency().daysLeft()))
                .orElse(null);

        ImmediateNextDto immediateNext = immediate == null
                ? null
                : new ImmediateNextDto(
                        immediate.dto().fixedTitle(),
                        immediate.nextDue().format(SHORT_DUE_FORMAT),
                        immediate.dto().urgency().daysLeftText(),
                        immediate.dto().urgency().category());

        return new RadarSummaryResponse(
                true,
                refZoned.toInstant().toString(),
                formatIndianFiscalQuarter(refLocalDate),
                new RadarCountsDto(computed.size(), critical, upcoming, open),
                immediateNext);
    }

    public ComplianceCalendarResponse getCalendar(String yearParam, String monthParam) {
        LocalDate istToday = ZonedDateTime.now(clock).withZoneSameInstant(IST_ZONE).toLocalDate();
        int year = parseValidatedYear(yearParam, istToday.getYear());
        int month = parseValidatedMonth(monthParam, istToday.getMonthValue() - 1);

        YearMonth ym = YearMonth.of(year, month + 1);
        int daysInMonth = ym.lengthOfMonth();
        int startDayOffset = ym.atDay(1).getDayOfWeek().getValue() - 1;

        List<CalendarDayDto> days = new ArrayList<>(daysInMonth);
        boolean isAdvanceTaxMonth = month == 2 || month == 5 || month == 8 || month == 11;
        boolean isOctober = month == 9;

        for (int d = 1; d <= daysInMonth; d++) {
            List<String> markers = new ArrayList<>();
            if (d == 7) {
                markers.add("TDS");
            }
            if (d == 11) {
                markers.add("GSTR1");
            }
            if (d == 15 && isAdvanceTaxMonth) {
                markers.add("ADV_TAX");
            }
            if (d == 15) {
                markers.add("PF_ESI");
            }
            if (d == 20) {
                markers.add("GSTR3B");
            }
            if ((d == 30 || d == 31) && isOctober) {
                markers.add("MCA");
            }
            days.add(new CalendarDayDto(d, markers));
        }

        return new ComplianceCalendarResponse(
                true, year, month, daysInMonth, startDayOffset, days);
    }

    private List<ComputedRuleDeadline> computeAllDeadlines(LocalDate refLocalDate) {
        List<ComplianceRule> entities = ruleRepository.findAllByOrderBySortOrderAscIdAsc();
        List<ComputedRuleDeadline> result = new ArrayList<>(entities.size());
        for (ComplianceRule rule : entities) {
            List<TrancheDto> tranches = parseTranches(rule.getTranchesJson());
            LocalDate nextDue = computeNextDueDate(rule, tranches, refLocalDate);
            UrgencyDto urgency = calculateUrgency(nextDue, refLocalDate);
            ComplianceDeadlineDto dto = new ComplianceDeadlineDto(
                    rule.getId(),
                    rule.getDueDay(),
                    rule.getDueMonth(),
                    tranches,
                    rule.getFrequency(),
                    rule.getFixedTitle(),
                    rule.getDisplayDate(),
                    rule.getDescription(),
                    rule.getPenalty(),
                    rule.getActionText(),
                    rule.getPracticeArea(),
                    rule.getIcon(),
                    nextDue.toString(),
                    nextDue.format(FULL_DUE_FORMAT),
                    urgency);
            result.add(new ComputedRuleDeadline(dto, nextDue));
        }
        return result;
    }

    private ComplianceRuleDto toRuleDto(ComplianceRule rule) {
        return new ComplianceRuleDto(
                rule.getId(),
                rule.getDueDay(),
                rule.getDueMonth(),
                parseTranches(rule.getTranchesJson()),
                rule.getFrequency(),
                rule.getFixedTitle(),
                rule.getDisplayDate(),
                rule.getDescription(),
                rule.getPenalty(),
                rule.getActionText(),
                rule.getPracticeArea(),
                rule.getIcon());
    }

    private List<TrancheDto> parseTranches(String tranchesJson) {
        if (tranchesJson == null || tranchesJson.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(tranchesJson, TRANCHE_LIST_TYPE);
        } catch (JacksonException ex) {
            throw new IllegalStateException("Invalid statutory tranches JSON configuration.", ex);
        }
    }

    private ZonedDateTime parseReferenceDateTime(String refDateStr) {
        if (refDateStr == null || refDateStr.isBlank()) {
            return ZonedDateTime.now(clock).withZoneSameInstant(IST_ZONE);
        }
        String trimmed = refDateStr.trim();
        try {
            return Instant.parse(trimmed).atZone(IST_ZONE);
        } catch (DateTimeParseException ignored) {
            // Try offset/zoned/local forms below
        }
        try {
            return OffsetDateTime.parse(trimmed).atZoneSameInstant(IST_ZONE);
        } catch (DateTimeParseException ignored) {
            // Try ZonedDateTime or LocalDate below
        }
        try {
            return ZonedDateTime.parse(trimmed).withZoneSameInstant(IST_ZONE);
        } catch (DateTimeParseException ignored) {
            // Try ISO LocalDateTime or LocalDate below
        }
        try {
            return LocalDateTime.parse(trimmed).atZone(IST_ZONE);
        } catch (DateTimeParseException ignored) {
            // Try ISO LocalDate below
        }
        try {
            return LocalDate.parse(trimmed).atStartOfDay(IST_ZONE);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException(
                    "Invalid refDate parameter. Expected ISO-8601 date or timestamp.");
        }
    }

    private LocalDate computeNextDueDate(
            ComplianceRule rule,
            List<TrancheDto> tranches,
            LocalDate refDate) {
        String frequency = rule.getFrequency();
        int year = refDate.getYear();

        if ("monthly".equalsIgnoreCase(frequency)) {
            int dueDay = rule.getDueDay() != null ? rule.getDueDay() : 15;
            YearMonth currentYm = YearMonth.from(refDate);
            LocalDate due = clampDay(currentYm, dueDay);
            if (refDate.isAfter(due)) {
                due = clampDay(currentYm.plusMonths(1), dueDay);
            }
            return due;
        }

        if ("quarterly".equalsIgnoreCase(frequency) && tranches != null && !tranches.isEmpty()) {
            List<LocalDate> candidates = new ArrayList<>(tranches.size() * 2);
            for (TrancheDto tranche : tranches) {
                int monthOneBased = tranche.month() + 1;
                candidates.add(clampDay(YearMonth.of(year, monthOneBased), tranche.day()));
                candidates.add(clampDay(YearMonth.of(year + 1, monthOneBased), tranche.day()));
            }
            Collections.sort(candidates);
            for (LocalDate candidate : candidates) {
                if (!candidate.isBefore(refDate)) {
                    return candidate;
                }
            }
            return candidates.get(0);
        }

        if ("annual".equalsIgnoreCase(frequency)) {
            int targetMonthOneBased = (rule.getDueMonth() != null ? rule.getDueMonth() : 9) + 1;
            int targetDay = rule.getDueDay() != null ? rule.getDueDay() : 31;
            LocalDate due = clampDay(YearMonth.of(year, targetMonthOneBased), targetDay);
            if (due.isBefore(refDate)) {
                due = clampDay(YearMonth.of(year + 1, targetMonthOneBased), targetDay);
            }
            return due;
        }

        int fallbackDay = rule.getDueDay() != null ? rule.getDueDay() : 15;
        return clampDay(YearMonth.from(refDate), fallbackDay);
    }

    private static LocalDate clampDay(YearMonth yearMonth, int day) {
        return yearMonth.atDay(Math.max(1, Math.min(day, yearMonth.lengthOfMonth())));
    }

    private UrgencyDto calculateUrgency(LocalDate dueDate, LocalDate refDate) {
        long daysLeft = ChronoUnit.DAYS.between(refDate, dueDate);

        if (daysLeft < 0) {
            long absDays = Math.abs(daysLeft);
            String daysText = "Overdue by " + absDays + " Day" + (absDays > 1 ? "s" : "");
            return new UrgencyDto(daysLeft, "critical", "Overdue", daysText, "Urgent Action Required");
        }
        if (daysLeft == 0) {
            return new UrgencyDto(0, "critical", "Critical", "Due Today!", "High Urgency (Due Today)");
        }
        if (daysLeft == 1) {
            return new UrgencyDto(1, "critical", "Critical", "Due Tomorrow", "High Urgency");
        }
        if (daysLeft <= 7) {
            return new UrgencyDto(
                    daysLeft, "critical", "Critical", "Due in " + daysLeft + " Days", "High Urgency");
        }
        if (daysLeft <= 15) {
            return new UrgencyDto(
                    daysLeft, "upcoming", "Upcoming", "Due in " + daysLeft + " Days", "Moderate Urgency");
        }
        return new UrgencyDto(
                daysLeft, "open", "Open Window", daysLeft + " Days Remaining", "Standard Filing Window");
    }

    private String formatIndianFiscalQuarter(LocalDate date) {
        int month = date.getMonthValue();
        int year = date.getYear();
        int fyStart = month >= 4 ? year : year - 1;
        String fyEndShort = String.format("%02d", (fyStart + 1) % 100);
        String quarter = (month >= 4 && month <= 6)
                ? "Q1"
                : (month >= 7 && month <= 9)
                        ? "Q2"
                        : (month >= 10 && month <= 12) ? "Q3" : "Q4";
        return String.format("FY %d-%s • %s", fyStart, fyEndShort, quarter);
    }

    private int parseValidatedYear(String yearParam, int defaultYear) {
        if (yearParam == null || yearParam.isBlank()) {
            return defaultYear;
        }
        int parsed;
        try {
            parsed = Integer.parseInt(yearParam.trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Year parameter must be a numeric integer between 1900 and 2100.");
        }
        if (parsed < 1900 || parsed > 2100) {
            throw new IllegalArgumentException("Year parameter must be between 1900 and 2100.");
        }
        return parsed;
    }

    private int parseValidatedMonth(String monthParam, int defaultZeroBasedMonth) {
        if (monthParam == null || monthParam.isBlank()) {
            return defaultZeroBasedMonth;
        }
        int parsed;
        try {
            parsed = Integer.parseInt(monthParam.trim());
        } catch (NumberFormatException ex) {
            throw new IllegalArgumentException("Month parameter must be a 0-based integer between 0 and 11.");
        }
        if (parsed < 0 || parsed > 11) {
            throw new IllegalArgumentException("Month parameter must be a 0-based integer between 0 and 11.");
        }
        return parsed;
    }

    private record ComputedRuleDeadline(ComplianceDeadlineDto dto, LocalDate nextDue) {}
}
