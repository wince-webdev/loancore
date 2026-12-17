package com.wince.loancore.scoring.domain;

import java.math.BigDecimal;

/**
 * Entrées typées du moteur de scoring (instantané complet, RG-SCO-07).
 * Les valeurs issues du comportement FinCore sont absentes si
 * {@code behaviorAvailable} est faux (mode dégradé, RG-SCO-08).
 */
public record ScoringInputs(
        BigDecimal debtToIncomeAfter,
        BigDecimal averageBalanceRatio,
        BigDecimal incomeRegularity,
        long insufficientFundsRefusals,
        BigDecimal incomeCoherenceRatio,
        String employmentType,
        int seniorityMonths,
        RepaymentHistory repaymentHistory,
        long accountAgeMonths,
        int ageYears,
        String kycLevel,
        boolean behaviorAvailable) {

    /** Historique de remboursement dans LoanCore (annexe B). */
    public enum RepaymentHistory { NONE, CLEAN, LATE_LE_30, LATE_GT_30 }
}
