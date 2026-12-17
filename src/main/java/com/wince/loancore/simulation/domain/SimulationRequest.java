package com.wince.loancore.simulation.domain;

import com.wince.loancore.product.domain.AmortizationType;
import com.wince.loancore.shared.domain.Currency;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Requête de simulation (POST /api/v1/simulations) — DTO validé.
 *
 * <p>Deux façons de renseigner les conditions :</p>
 * <ul>
 *   <li>{@code productId} présent → taux, frais, assurance, différé et
 *       devise viennent du produit (bornes vérifiées, CA-PRD-01) ;</li>
 *   <li>sinon → conditions explicites obligatoires.</li>
 * </ul>
 * <p>Taux et pourcentages en fractions : 0.12 = 12 %.</p>
 */
public record SimulationRequest(
        Long productId,

        @NotNull(message = "Le capital est obligatoire")
        @DecimalMin(value = "0.0001", message = "Le capital doit être positif")
        BigDecimal principal,

        BigDecimal annualNominalRate,
        @Min(value = 1, message = "La durée doit être d'au moins 1 mois")
        Integer termMonths,
        AmortizationType amortizationType,

        @Min(value = 0, message = "Le différé ne peut pas être négatif")
        Integer gracePeriodMonths,
        BigDecimal originationFeePercent,
        BigDecimal originationFeeMin,
        BigDecimal originationFeeMax,
        BigDecimal insuranceAnnualPercent,
        Currency currency,
        LocalDate firstDueDate) {

    /** Sans produit, les conditions explicites sont obligatoires. */
    @AssertTrue(message = "annualNominalRate, termMonths et amortizationType sont obligatoires sans productId")
    public boolean hasCompleteTerms() {
        return productId != null || (annualNominalRate != null && termMonths != null && amortizationType != null);
    }

    /** Conditions explicites avancées (sans produit). */
    public SimulationRequest(Long productId, BigDecimal principal, BigDecimal annualNominalRate,
                             Integer termMonths, AmortizationType amortizationType,
                             Integer gracePeriodMonths, Currency currency, LocalDate firstDueDate) {
        this(productId, principal, annualNominalRate, termMonths, amortizationType,
                gracePeriodMonths, null, null, null, null, currency, firstDueDate);
    }
}
