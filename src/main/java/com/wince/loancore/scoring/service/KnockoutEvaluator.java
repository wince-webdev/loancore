package com.wince.loancore.scoring.service;

import com.wince.loancore.application.application.ApplicationService;
import com.wince.loancore.scoring.domain.ScoringContext;
import java.util.ArrayList;
import java.util.List;

/**
 * Règles éliminatoires (RG-SCO-01), évaluées en premier ; chacune
 * produit un code motif `KO-*`. Un seul knock-out suffit à rejeter.
 */
public final class KnockoutEvaluator {

    private KnockoutEvaluator() {
    }

    public static List<String> evaluate(ScoringContext ctx) {
        List<String> codes = new ArrayList<>();
        if (ctx.ageYears() < 18) {
            codes.add("KO-AGE-MIN");
        }
        if (ctx.ageAtMaturityYears() > ctx.maxAgeAtMaturityYears()) {
            codes.add("KO-AGE-MAX");
        }
        if (ApplicationService.kycRankPub(ctx.kycLevel()) < ApplicationService.kycRankPub(ctx.requiredKycLevel())) {
            codes.add("KO-KYC");
        }
        if (ctx.hasActiveDefault()) {
            codes.add("KO-ACTIVE-DEFAULT");
        }
        if (ctx.maxDaysPastDue() > 30) {
            codes.add("KO-DPD");
        }
        if (ctx.debtToIncomeAfter() != null
                && ctx.debtToIncomeAfter().compareTo(ctx.hardDtiCap()) > 0) {
            codes.add("KO-DTI");
        }
        if (!ctx.disbursementAccountActive()) {
            codes.add("KO-ACCOUNT");
        }
        if (ctx.hasDuplicateActiveApplication()) {
            codes.add("KO-DUPLICATE");
        }
        return List.copyOf(codes);
    }
}
