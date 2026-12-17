package com.wince.loancore.simulation.domain;

import com.wince.loancore.product.domain.AmortizationType;
import com.wince.loancore.shared.domain.Currency;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Réponse de simulation : résumé chiffré (RG-SIM-08) + échéancier complet.
 *
 * <ul>
 *   <li>{@code regularInstallmentTotal} : total d'une échéance courante
 *       (annuité + assurance en mode ANNUITY ; intérêts + assurance en
 *       BULLET hors dernière échéance qui rembourse aussi le capital).</li>
 *   <li>{@code totalRepayable} : principal + intérêts + assurance —
 *       ce que le client rembourse effectivement via l'échéancier.</li>
 *   <li>{@code totalCost} : coût du crédit = intérêts + assurance +
 *       frais de dossier.</li>
 * </ul>
 */
public record SimulationResponse(
        BigDecimal principal,
        BigDecimal annualNominalRate,
        int termMonths,
        int gracePeriodMonths,
        AmortizationType amortizationType,
        Currency currency,
        BigDecimal regularInstallmentTotal,
        BigDecimal originationFee,
        BigDecimal totalInterest,
        BigDecimal totalInsurance,
        BigDecimal totalCost,
        BigDecimal totalRepayable,
        BigDecimal teg,
        LocalDate firstDueDate,
        LocalDate maturityDate,
        List<Installment> schedule) {
}
