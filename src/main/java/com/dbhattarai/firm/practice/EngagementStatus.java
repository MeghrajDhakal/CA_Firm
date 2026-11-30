package com.dbhattarai.firm.practice;

public enum EngagementStatus {
    NOT_STARTED,
    DOCS_PENDING,
    IN_PREP,
    PARTNER_REVIEW,
    FILED,
    ACKNOWLEDGED;

    public boolean isFinalCloseout() {
        return this == FILED || this == ACKNOWLEDGED;
    }
}
