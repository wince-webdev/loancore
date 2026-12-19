package com.wince.loancore.repayment.application;

import com.wince.loancore.repayment.domain.AllocationPlan;
import com.wince.loancore.repayment.domain.Payment;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Réponse d'un remboursement (API + reprise) : le paiement et son allocation. */
public record RepaymentResult(
        UUID paymentId,
        String status,
        BigDecimal amount,
        UUID fincorePostingId,
        Instant completedAt,
        BigDecimal principalAllocated,
        BigDecimal interestAllocated,
        BigDecimal insuranceAllocated,
        BigDecimal penaltyAllocated) {

    public static RepaymentResult of(Payment payment, AllocationPlan plan) {
        return new RepaymentResult(payment.getId(), payment.getStatus().name(), payment.getAmount(),
                payment.getFincorePostingId(), payment.getCompletedAt(),
                plan.principalTotal(), plan.interestTotal(), plan.insuranceTotal(), plan.penaltyTotal());
    }
}
