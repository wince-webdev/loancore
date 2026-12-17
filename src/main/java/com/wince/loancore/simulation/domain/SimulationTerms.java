package com.wince.loancore.simulation.domain;

import com.wince.loancore.product.domain.AmortizationType;
import com.wince.loancore.shared.domain.Currency;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Conditions résolues d'une simulation (produit ou saisie explicite).
 * Taux et pourcentages en <strong>fractions</strong> : 0.12 = 12 %.
 * Tous les champs sont déjà normalisés par le service (jamais nulls).
 */
public record SimulationTerms(
        BigDecimal principal,
        BigDecimal annualNominalRate,
        int termMonths,
        AmortizationType amortizationType,
        int gracePeriodMonths,
        BigDecimal originationFee,
        BigDecimal insuranceAnnualPercent,
        Currency currency,
        LocalDate firstDueDate) {
}
