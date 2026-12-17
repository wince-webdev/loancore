package com.wince.loancore.scoring.domain;

import java.math.BigDecimal;

/**
 * Contexte des règles éliminatoires (knock-outs, RG-SCO-01),
 * évaluées avant le calcul du score.
 */
public record ScoringContext(
        int ageYears,
        int ageAtMaturityYears,
        String kycLevel,
        String requiredKycLevel,
        boolean hasActiveDefault,
        int maxDaysPastDue,
        BigDecimal debtToIncomeAfter,
        BigDecimal hardDtiCap,
        boolean disbursementAccountActive,
        boolean hasDuplicateActiveApplication,
        int maxAgeAtMaturityYears) {
}
