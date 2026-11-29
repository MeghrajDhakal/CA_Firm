package com.dbhattarai.firm.publicsite.controller;

import com.dbhattarai.firm.publicsite.dto.OfficeDetailResponse;
import com.dbhattarai.firm.publicsite.dto.OfficeStatusResponse;
import com.dbhattarai.firm.publicsite.dto.OfficesListResponse;
import com.dbhattarai.firm.publicsite.service.OfficeService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public REST controller for regional chamber metadata and IST availability status.
 */
@RestController
@RequestMapping("/api/offices")
public class OfficeController {

    private final OfficeService officeService;

    public OfficeController(OfficeService officeService) {
        this.officeService = officeService;
    }

    @GetMapping({"", "/"})
    public OfficesListResponse getAllOffices() {
        return officeService.getAllOffices();
    }

    @GetMapping("/{id}")
    public OfficeDetailResponse getOffice(@PathVariable("id") String id) {
        return officeService.getOffice(id);
    }

    @GetMapping("/{id}/status")
    public OfficeStatusResponse getOfficeStatus(@PathVariable("id") String id) {
        return officeService.getOfficeStatus(id);
    }
}
