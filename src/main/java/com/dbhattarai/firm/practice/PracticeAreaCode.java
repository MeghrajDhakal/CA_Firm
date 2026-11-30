package com.dbhattarai.firm.practice;

public enum PracticeAreaCode {
    ITR(false),
    GST(false),
    TAX_AUDIT_44AB(true),
    STATUTORY_AUDIT(true),
    MCA_ROC(false),
    CMA_ADVISORY(false);

    private final boolean requiresUdin;

    PracticeAreaCode(boolean requiresUdin) {
        this.requiresUdin = requiresUdin;
    }

    public boolean requiresUdin() {
        return requiresUdin;
    }
}
