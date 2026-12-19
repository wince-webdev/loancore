package com.wince.loancore.repayment.domain;

/** Issue d'une tentative de prélèvement automatique (RG-REP-03/04, table V7). */
public enum AttemptResult {
    SUCCESS,
    INSUFFICIENT_FUNDS,
    ACCOUNT_BLOCKED,
    TECHNICAL_ERROR
}
