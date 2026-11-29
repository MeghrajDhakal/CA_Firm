package com.dbhattarai.firm.publicsite.controller;

import com.dbhattarai.firm.publicsite.dto.BookConsultationRequest;
import com.dbhattarai.firm.publicsite.dto.BookConsultationResponse;
import com.dbhattarai.firm.publicsite.dto.InquiriesResponse;
import com.dbhattarai.firm.publicsite.dto.PracticeAreasResponse;
import com.dbhattarai.firm.publicsite.dto.QuickCallbackRequest;
import com.dbhattarai.firm.publicsite.dto.QuickCallbackResponse;
import com.dbhattarai.firm.publicsite.service.ConsultationService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for public consultation intake and admin inquiry inspection.
 */
@RestController
@RequestMapping("/api/consultations")
public class ConsultationController {

    private final ConsultationService consultationService;

    public ConsultationController(ConsultationService consultationService) {
        this.consultationService = consultationService;
    }

    @GetMapping("/practice-areas")
    public PracticeAreasResponse getPracticeAreas() {
        return consultationService.getPracticeAreas();
    }

    @PostMapping("/book")
    public ResponseEntity<BookConsultationResponse> bookConsultation(
            @RequestBody(required = false) BookConsultationRequest request) {
        return ResponseEntity.status(201).body(consultationService.bookConsultation(request));
    }

    @PostMapping("/quick-callback")
    public ResponseEntity<QuickCallbackResponse> requestQuickCallback(
            @RequestBody(required = false) QuickCallbackRequest request) {
        return ResponseEntity.status(201).body(consultationService.requestQuickCallback(request));
    }

    @GetMapping("/inquiries")
    @PreAuthorize("hasRole('ADMIN')")
    public InquiriesResponse getInquiries() {
        return consultationService.getInquiries();
    }
}
