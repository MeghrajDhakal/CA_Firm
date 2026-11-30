package com.dbhattarai.firm.practice;

import java.time.Instant;
import java.time.LocalDate;

public record EngagementDto(
    Long id,
    Long clientId,
    String clientName,
    String title,
    PracticeAreaCode practiceArea,
    String fiscalYear,
    String assessmentYear,
    EngagementStatus status,
    LocalDate dueDate,
    Long assignedToId,
    String assignedToName,
    String udin,
    String notes,
    Instant createdAt,
    Instant updatedAt
) {

    public static EngagementDto from(Engagement e, String udin) {
        return new EngagementDto(
            e.getId(),
            e.getClient().getId(),
            e.getClient().getName(),
            e.getTitle(),
            e.getPracticeArea(),
            e.getFiscalYear(),
            e.getAssessmentYear(),
            e.getStatus(),
            e.getDueDate(),
            e.getAssignedTo().getId(),
            e.getAssignedTo().getFullName(),
            udin,
            e.getNotes(),
            e.getCreatedAt(),
            e.getUpdatedAt()
        );
    }
}
