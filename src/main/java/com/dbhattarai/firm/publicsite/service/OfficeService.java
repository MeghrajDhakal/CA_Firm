package com.dbhattarai.firm.publicsite.service;

import com.dbhattarai.firm.publicsite.dto.OfficeDetailResponse;
import com.dbhattarai.firm.publicsite.dto.OfficeDto;
import com.dbhattarai.firm.publicsite.dto.OfficeStatusDto;
import com.dbhattarai.firm.publicsite.dto.OfficeStatusResponse;
import com.dbhattarai.firm.publicsite.dto.OfficesListResponse;
import com.dbhattarai.firm.publicsite.exception.ResourceNotFoundException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Domain service providing regional office metadata and real-time IST operating status.
 */
@Service
public class OfficeService {

    public static final ZoneId IST_ZONE = ZoneId.of("Asia/Kolkata");
    private static final List<Integer> MON_SAT_DAYS = List.of(1, 2, 3, 4, 5, 6);
    private static final Map<String, OfficeDefinition> OFFICES = buildOffices();

    private final Clock clock;

    @Autowired
    public OfficeService() {
        this(Clock.system(IST_ZONE));
    }

    public OfficeService(Clock clock) {
        this.clock = clock;
    }

    private static Map<String, OfficeDefinition> buildOffices() {
        Map<String, OfficeDefinition> map = new LinkedHashMap<>();
        map.put("guwahati", new OfficeDefinition(
                "guwahati",
                "Guwahati Central Chamber",
                "Assam",
                "Aditya Tower, 3rd Floor, G.S. Road, Christian Basti, Guwahati, Assam 781005",
                "+91 87984 78199",
                "+91 361 297 0000",
                "info@dbhattarai.co.in",
                "https://maps.google.com/?q=Christian+Basti+Guwahati+Assam",
                "Monday – Saturday: 10:00 AM – 7:00 PM",
                MON_SAT_DAYS,
                10,
                19,
                LocalTime.of(10, 0),
                LocalTime.of(19, 0),
                "Central practice facility handling corporate audits, high-value GST litigation, and state advisory mandates."));
        map.put("naharlagun", new OfficeDefinition(
                "naharlagun",
                "Naharlagun Branch Office",
                "Arunachal Pradesh",
                "Near Clock Tower, E-Sector, Naharlagun, Papum Pare, Arunachal Pradesh 791110",
                "+91 87984 78199",
                "+91 360 224 0000",
                "arunachal@dbhattarai.co.in",
                "https://maps.google.com/?q=Clock+Tower+Naharlagun+Arunachal+Pradesh",
                "Monday – Saturday: 10:00 AM – 6:30 PM",
                MON_SAT_DAYS,
                10,
                18.5,
                LocalTime.of(10, 0),
                LocalTime.of(18, 30),
                "Regional gateway facilitating border-region commerce, tribal tax advisory, and infrastructure contractor compliance."));
        return Collections.unmodifiableMap(map);
    }

    public OfficesListResponse getAllOffices() {
        List<OfficeDto> officeList = OFFICES.values().stream()
                .map(def -> toOfficeDto(def, computeStatus(def)))
                .toList();
        return new OfficesListResponse(true, officeList.size(), officeList);
    }

    public OfficeDetailResponse getOffice(String id) {
        OfficeDefinition def = findOffice(id, "Requested office was not found.");
        return new OfficeDetailResponse(true, toOfficeDto(def, computeStatus(def)));
    }

    public OfficeStatusResponse getOfficeStatus(String id) {
        OfficeDefinition def = findOffice(id, "Office not found");
        OfficeStatusDto status = computeStatus(def);
        return new OfficeStatusResponse(
                true,
                def.id(),
                status.isOpen(),
                status.statusBadge(),
                status.currentIST());
    }

    private OfficeDefinition findOffice(String rawId, String notFoundMessage) {
        if (rawId == null || rawId.isBlank()) {
            throw new ResourceNotFoundException(notFoundMessage);
        }
        OfficeDefinition def = OFFICES.get(rawId.trim().toLowerCase(Locale.ROOT));
        if (def == null) {
            throw new ResourceNotFoundException(notFoundMessage);
        }
        return def;
    }

    private OfficeStatusDto computeStatus(OfficeDefinition office) {
        ZonedDateTime istNow = ZonedDateTime.now(clock).withZoneSameInstant(IST_ZONE);
        DayOfWeek dow = istNow.getDayOfWeek();
        boolean isOperatingDay = dow != DayOfWeek.SUNDAY;

        LocalTime currentTime = istNow.toLocalTime();
        boolean isWithinHours = !currentTime.isBefore(office.openTime())
                && currentTime.isBefore(office.closeTime());
        boolean isOpen = isOperatingDay && isWithinHours;

        String statusBadge = isOpen
                ? "Open Today"
                : (isOperatingDay ? "Opens at 10:00 AM" : "Closed on Sunday");

        return new OfficeStatusDto(
                isOpen,
                statusBadge,
                istNow.toOffsetDateTime().truncatedTo(ChronoUnit.MILLIS).toString());
    }

    private OfficeDto toOfficeDto(OfficeDefinition def, OfficeStatusDto status) {
        return new OfficeDto(
                def.id(),
                def.name(),
                def.state(),
                def.address(),
                def.phone(),
                def.landline(),
                def.email(),
                def.mapsUrl(),
                def.hours(),
                def.operatingDays(),
                def.openHour(),
                def.closeHour(),
                def.description(),
                status);
    }

    private record OfficeDefinition(
            String id,
            String name,
            String state,
            String address,
            String phone,
            String landline,
            String email,
            String mapsUrl,
            String hours,
            List<Integer> operatingDays,
            Number openHour,
            Number closeHour,
            LocalTime openTime,
            LocalTime closeTime,
            String description) {}
}
