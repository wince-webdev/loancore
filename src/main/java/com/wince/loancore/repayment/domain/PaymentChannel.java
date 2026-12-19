package com.wince.loancore.repayment.domain;

/** Canal du remboursement (CHECK de la table payment, V7). */
public enum PaymentChannel {
    MANUAL,
    AUTO_DEBIT,
    EARLY_REPAYMENT,
    THIRD_PARTY
}
