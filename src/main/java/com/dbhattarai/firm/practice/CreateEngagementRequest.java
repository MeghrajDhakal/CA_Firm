package com.dbhattarai.firm.practice;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

public record CreateEngagementRequest(
    @NotNull(message = "clientId is required") Long clientId,
    @NotBlank(message = "title is required") @Size(max = 180) String title,
    @NotNull(message = "practiceArea is required") PracticeAreaCode practiceArea,
    @NotBlank(message = "fiscalYear is required") @Size(max = 16) String fiscalYear,
    @Size(max = 16) String assessmentYear,
    LocalDate dueDate,
    @NotNull(message = "assignedToId is required") Long assignedToId,
    Long partnerId,
    String notes
) {}
