package com.dbhattarai.firm.ai;

import com.dbhattarai.firm.publicsite.dto.BookConsultationRequest;
import com.dbhattarai.firm.publicsite.dto.BookConsultationResponse;
import com.dbhattarai.firm.publicsite.dto.ComplianceDeadlinesResponse;
import com.dbhattarai.firm.publicsite.dto.OfficeStatusResponse;
import com.dbhattarai.firm.publicsite.dto.PracticeAreasResponse;
import com.dbhattarai.firm.publicsite.service.ComplianceService;
import com.dbhattarai.firm.publicsite.service.ConsultationService;
import com.dbhattarai.firm.publicsite.service.OfficeService;
import java.util.List;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/**
 * Spring AI {@code @Tool} adapter exposing strictly public advisory capabilities
 * (compliance radar, IST office availability, consultation intake, and RAG guidance)
 * without touching internal portal PII or billing services.
 */
@Component
public class PublicAdvisoryTools {

    private final ComplianceService complianceService;
    private final OfficeService officeService;
    private final ConsultationService consultationService;
    private final StatutoryRagService statutoryRagService;

    public PublicAdvisoryTools(
            ComplianceService complianceService,
            OfficeService officeService,
            ConsultationService consultationService,
            StatutoryRagService statutoryRagService) {
        this.complianceService = complianceService;
        this.officeService = officeService;
        this.consultationService = consultationService;
        this.statutoryRagService = statutoryRagService;
    }

    @Tool(description = "Retrieve current Indian statutory compliance deadlines and urgency status in IST.")
    public ComplianceDeadlinesResponse getUpcomingDeadlines(
            @ToolParam(description = "Optional ISO-8601 date or timestamp reference") String refDate) {
        return complianceService.getDeadlines(refDate);
    }

    @Tool(description = "Check real-time IST chamber availability for Guwahati or Naharlagun office.")
    public OfficeStatusResponse getOfficeStatus(
            @ToolParam(description = "Office identifier: guwahati or naharlagun") String officeId) {
        return officeService.getOfficeStatus(officeId);
    }

    @Tool(description = "List D Bhattarai & Co practice areas and regional office hubs.")
    public PracticeAreasResponse getPracticeAreas() {
        return consultationService.getPracticeAreas();
    }

    @Tool(description = "Search statutory CA practice guidance (Income Tax Sec 44AB/44AA, GST, MCA, UDIN) via RAG.")
    public List<StatutoryRagService.KnowledgeMatch> searchStatutoryGuidance(
            @ToolParam(description = "User question or statutory keyword query") String query) {
        return statutoryRagService.searchGuidance(query, 3);
    }

    @Tool(description = "Register a validated client consultation booking and generate a DBC booking reference.")
    public BookConsultationResponse bookConsultation(
            @ToolParam(description = "Client or entity full name") String clientName,
            @ToolParam(description = "Client contact phone number with 8+ digits") String clientPhone,
            @ToolParam(description = "Practice area ID or label") String practiceArea,
            @ToolParam(description = "Office hub ID or label") String office,
            @ToolParam(description = "Consultation mode ID or label") String mode,
            @ToolParam(description = "Optional consultation notes") String notes) {
        return consultationService.bookConsultation(
                new BookConsultationRequest(clientName, clientPhone, practiceArea, office, mode, notes));
    }
}
