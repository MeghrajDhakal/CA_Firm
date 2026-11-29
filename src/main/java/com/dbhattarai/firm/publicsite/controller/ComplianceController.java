package com.dbhattarai.firm.publicsite.controller;

import com.dbhattarai.firm.publicsite.dto.ComplianceCalendarResponse;
import com.dbhattarai.firm.publicsite.dto.ComplianceDeadlinesResponse;
import com.dbhattarai.firm.publicsite.dto.ComplianceRulesResponse;
import com.dbhattarai.firm.publicsite.dto.RadarSummaryResponse;
import com.dbhattarai.firm.publicsite.service.ComplianceService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public REST controller for statutory compliance rules, deadlines, radar summary, and calendar.
 */
@RestController
@RequestMapping("/api/compliance")
public class ComplianceController {

    private final ComplianceService complianceService;

    public ComplianceController(ComplianceService complianceService) {
        this.complianceService = complianceService;
    }

    @GetMapping("/rules")
    public ComplianceRulesResponse getRules() {
        return complianceService.getRules();
    }

    @GetMapping("/deadlines")
    public ComplianceDeadlinesResponse getDeadlines(
            @RequestParam(name = "refDate", required = false) String refDate) {
        return complianceService.getDeadlines(refDate);
    }

    @GetMapping("/radar-summary")
    public RadarSummaryResponse getRadarSummary(
            @RequestParam(name = "refDate", required = false) String refDate) {
        return complianceService.getRadarSummary(refDate);
    }

    @GetMapping("/calendar")
    public ComplianceCalendarResponse getCalendar(
            @RequestParam(name = "year", required = false) String year,
            @RequestParam(name = "month", required = false) String month) {
        return complianceService.getCalendar(year, month);
    }
}
