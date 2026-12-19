package com.wince.loancore.repayment.domain;

import com.wince.loancore.loan.domain.RepaymentInstallment;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Répartit un montant payé sur les échéances (RG-REP-02), purement et sans
 * état : échéance impayée la plus ancienne d'abord, puis dans chaque
 * échéance pénalités → assurance → intérêts → capital ; l'excédent glisse
 * sur l'échéance suivante.
 *
 * <p>Fonction pure ⇒ testable à la main (CA-REP-01) et rejouable.</p>
 */
public final class AllocationPlanner {

    private AllocationPlanner() {
    }

    /**
     * @param installments échéances triées par numéro
     * @param amount       montant payé (positif)
     * @return plan dont le total est au plus {@code amount} (égal si la dette
     *         restante suffit, cas garanti par l'appelant qui refuse le surplus)
     */
    public static AllocationPlan plan(List<RepaymentInstallment> installments, BigDecimal amount) {
        BigDecimal[] remaining = {amount};
        List<AllocationPlan.Line> lines = new ArrayList<>();
        for (RepaymentInstallment installment : installments) {
            if (remaining[0].signum() == 0) {
                break;
            }
            if (installment.isFullyPaid()) {
                continue;
            }
            BigDecimal penalty = take(remaining, installment.remainingPenalty());
            BigDecimal insurance = take(remaining, installment.remainingInsurance());
            BigDecimal interest = take(remaining, installment.remainingInterest());
            BigDecimal principal = take(remaining, installment.remainingPrincipal());
            BigDecimal lineTotal = penalty.add(insurance).add(interest).add(principal);
            if (lineTotal.signum() > 0) {
                lines.add(new AllocationPlan.Line(installment.getId(), installment.getNumber(),
                        penalty, insurance, interest, principal));
            }
        }
        BigDecimal total = amount.subtract(remaining[0]);
        return new AllocationPlan(List.copyOf(lines), total);
    }

    /** Impute au plus {@code available} sur {@code due}, décrémente le reliquat. */
    private static BigDecimal take(BigDecimal[] remaining, BigDecimal due) {
        BigDecimal part = remaining[0].min(due);
        remaining[0] = remaining[0].subtract(part);
        return part;
    }
}
