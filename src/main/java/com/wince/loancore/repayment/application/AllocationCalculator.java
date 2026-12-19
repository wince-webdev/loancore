package com.wince.loancore.repayment.application;

import com.wince.loancore.loan.domain.RepaymentInstallment;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/**
 * Allocation d'un montant payé sur l'échéancier (RG-REP-02) — logique pure,
 * sans Spring ni persistance, testable unitairement.
 *
 * <p>Règles : échéances les plus anciennes d'abord (numéro croissant) ;
 * au sein d'une échéance : pénalités → assurance → intérêts → capital ;
 * l'excédent enchaîne sur l'échéance suivante. Les frais de dossier
 * ({@code feeDue}) sont toujours nuls dans l'échéancier (déduits du
 * décaissement net) : ils ne participent jamais à l'allocation.</p>
 */
public final class AllocationCalculator {

    private AllocationCalculator() {
    }

    /** Montants alloués sur une composante d'échéance. */
    public record ComponentAmounts(BigDecimal penalty, BigDecimal insurance,
                                   BigDecimal interest, BigDecimal principal) {
        public BigDecimal total() {
            return penalty.add(insurance).add(interest).add(principal);
        }
    }

    /** Ligne d'allocation : ce que le paiement couvre sur une échéance. */
    public record Line(int installmentNumber, UUID installmentId, LocalDate dueDate,
                       ComponentAmounts amounts) {
    }

    /** Résultat complet : lignes d'allocation + somme allouée (toujours = montant payé). */
    public record Allocation(List<Line> lines, BigDecimal totalAllocated) {
    }

    /** Solde restant dû total sur un échéancier (hors frais, toujours nuls). */
    public static BigDecimal totalRemainingDue(List<RepaymentInstallment> installments) {
        BigDecimal total = BigDecimal.ZERO;
        for (RepaymentInstallment inst : installments) {
            total = total.add(remainingPenalty(inst)).add(remainingInsurance(inst))
                    .add(remainingInterest(inst)).add(remainingPrincipal(inst));
        }
        return total;
    }

    /**
     * Répartit {@code amount} sur les échéances (triées par numéro croissant).
     *
     * @throws IllegalStateException si {@code amount} dépasse le solde restant dû
     *         (le service métier valide avant d'appeler).
     */
    public static Allocation allocate(BigDecimal amount, List<RepaymentInstallment> installments) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("Montant de remboursement positif attendu.");
        }
        List<RepaymentInstallment> ordered = installments.stream()
                .sorted(Comparator.comparingInt(RepaymentInstallment::getNumber))
                .toList();
        BigDecimal remaining = amount;
        List<Line> lines = new ArrayList<>();

        for (RepaymentInstallment inst : ordered) {
            if (remaining.signum() <= 0) {
                break;
            }
            BigDecimal penalty = min(remaining, remainingPenalty(inst));
            remaining = remaining.subtract(penalty);
            BigDecimal insurance = min(remaining, remainingInsurance(inst));
            remaining = remaining.subtract(insurance);
            BigDecimal interest = min(remaining, remainingInterest(inst));
            remaining = remaining.subtract(interest);
            BigDecimal principal = min(remaining, remainingPrincipal(inst));
            remaining = remaining.subtract(principal);

            if (penalty.signum() > 0 || insurance.signum() > 0
                    || interest.signum() > 0 || principal.signum() > 0) {
                lines.add(new Line(inst.getNumber(), inst.getId(), inst.getDueDate(),
                        new ComponentAmounts(penalty, insurance, interest, principal)));
            }
        }
        if (remaining.signum() > 0) {
            throw new IllegalStateException("Montant non allouable : solde restant dû insuffisant.");
        }
        BigDecimal allocated = amount;
        return new Allocation(List.copyOf(lines), allocated);
    }

    /** Toutes les échéances sont-elles soldées (capital, intérêts, assurance, pénalités) ? */
    public static boolean allInstallmentsPaid(List<RepaymentInstallment> installments) {
        for (RepaymentInstallment inst : installments) {
            if (remainingPrincipal(inst).signum() > 0 || remainingInterest(inst).signum() > 0
                    || remainingInsurance(inst).signum() > 0 || remainingPenalty(inst).signum() > 0) {
                return false;
            }
        }
        return !installments.isEmpty();
    }

    /** Capital restant dû d'une échéance. */
    public static BigDecimal remainingPrincipal(RepaymentInstallment inst) {
        return inst.getPrincipalDue().subtract(inst.getPrincipalPaid());
    }

    /** Intérêts restant dus d'une échéance. */
    public static BigDecimal remainingInterest(RepaymentInstallment inst) {
        return inst.getInterestDue().subtract(inst.getInterestPaid());
    }

    /** Assurance restante due d'une échéance. */
    public static BigDecimal remainingInsurance(RepaymentInstallment inst) {
        return inst.getInsuranceDue().subtract(inst.getInsurancePaid());
    }

    /** Pénalités restantes dues d'une échéance. */
    public static BigDecimal remainingPenalty(RepaymentInstallment inst) {
        return inst.getPenaltyDue().subtract(inst.getPenaltyPaid());
    }

    private static BigDecimal min(BigDecimal a, BigDecimal b) {
        return a.compareTo(b) <= 0 ? a : b;
    }
}
