package com.wince.loancore.repayment.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Plan d'allocation d'un paiement (RG-REP-02) : pour chaque échéance touchée,
 * la part imputée à chaque composante dans l'ordre pénalités → assurance →
 * intérêts → capital.
 *
 * <p>Le plan est calculé <em>avant</em> l'appel FinCore puis rejoué tel quel :
 * c'est ce qui rend un rejeu identique au premier passage (RG-REP-08).</p>
 */
public record AllocationPlan(List<Line> lines, BigDecimal total) {

    /** Imputation sur une échéance donnée. */
    public record Line(UUID installmentId, int installmentNumber,
                       BigDecimal penalty, BigDecimal insurance,
                       BigDecimal interest, BigDecimal principal) {

        public BigDecimal total() {
            return penalty.add(insurance).add(interest).add(principal);
        }
    }

    public static AllocationPlan empty() {
        return new AllocationPlan(List.of(), BigDecimal.ZERO);
    }

    public BigDecimal penaltyTotal() {
        return sum(Line::penalty);
    }

    public BigDecimal insuranceTotal() {
        return sum(Line::insurance);
    }

    public BigDecimal interestTotal() {
        return sum(Line::interest);
    }

    public BigDecimal principalTotal() {
        return sum(Line::principal);
    }

    private BigDecimal sum(java.util.function.Function<Line, BigDecimal> part) {
        return lines.stream().map(part).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
