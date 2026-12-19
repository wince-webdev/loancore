package com.wince.loancore.loan.domain;

/** Machine à états du prêt (§5.3, côté prêt). */
public enum LoanStatus {
    CONTRACT_ISSUED,
    SIGNED,
    DISBURSING,
    ACTIVE,
    DISBURSEMENT_FAILED,
    CLOSED,
    DEFAULTED,
    WRITTEN_OFF,
    RESCHEDULED,
    EXPIRED
}
