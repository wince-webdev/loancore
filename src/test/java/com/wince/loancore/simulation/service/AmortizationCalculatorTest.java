package com.wince.loancore.simulation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import com.wince.loancore.product.domain.AmortizationType;
import com.wince.loancore.shared.domain.Currency;
import com.wince.loancore.simulation.domain.Installment;
import com.wince.loancore.simulation.domain.SimulationResponse;
import com.wince.loancore.simulation.domain.SimulationTerms;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Vecteurs CA-SIM-01..04 du cahier des charges (phase L2).
 * Les valeurs attendues sont celles de {@code docs/FORMULES.md},
 * calculées indépendamment (à la main / spreadsheet), jamais recopiées
 * depuis la sortie du code.
 */
class AmortizationCalculatorTest {

    private static SimulationTerms terms(BigDecimal principal, String annualRate, int term,
                                         AmortizationType type, int grace, BigDecimal fee,
                                         String insurancePercent, LocalDate firstDue) {
        return new SimulationTerms(principal, new BigDecimal(annualRate), term, type, grace, fee,
                new BigDecimal(insurancePercent), Currency.XOF, firstDue);
    }

    private static BigDecimal sumCapital(SimulationResponse r) {
        return r.schedule().stream().map(Installment::principalDue).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** CA-SIM-01 : vecteur de référence — annuité 88 849, Σ intérêts 66 186. */
    @Test
    void caSim01_annuityReferenceVector() {
        SimulationResponse r = AmortizationCalculator.compute(terms(
                new BigDecimal("1000000"), "0.12", 12, AmortizationType.ANNUITY, 0,
                BigDecimal.ZERO, "0", LocalDate.of(2026, 2, 1)));

        assertThat(r.schedule()).hasSize(12);
        assertThat(r.regularInstallmentTotal()).isEqualByComparingTo("88849");
        assertThat(r.schedule().get(0).interestDue()).isEqualByComparingTo("10000");
        assertThat(r.schedule().get(0).principalDue()).isEqualByComparingTo("78849");
        assertThat(r.totalInterest()).isEqualByComparingTo("66186");
        assertThat(sumCapital(r)).isEqualByComparingTo("1000000");
        assertThat(r.schedule().get(11).capitalRemainingEnd()).isEqualByComparingTo("0");
        // Sans frais ni assurance : TEG = (1 + 0,01)^12 − 1 = taux EFFECTIF annuel (12,68 %),
        // supérieur au nominal 12 % — c'est la formule RG-SIM-06, pas le taux nominal.
        assertThat(r.teg()).isCloseTo(new BigDecimal("0.126825"), within(new BigDecimal("0.00001")));
    }

    /** CA-SIM-02 : frais 1 % + assurance 0,6 %/an → TEG ≈ 16,06 % > 12 %, reproductible. */
    @Test
    void caSim02_tegWithFeesAndInsuranceExceedsNominal() {
        SimulationTerms t = terms(new BigDecimal("1000000"), "0.12", 12, AmortizationType.ANNUITY, 0,
                new BigDecimal("10000"), "0.006", LocalDate.of(2026, 2, 1));
        SimulationResponse r = AmortizationCalculator.compute(t);
        SimulationResponse again = AmortizationCalculator.compute(t);

        assertThat(r.teg()).isGreaterThan(new BigDecimal("0.12"));
        assertThat(r.teg()).isCloseTo(new BigDecimal("0.1606"), within(new BigDecimal("0.0005")));
        assertThat(again.teg()).isEqualByComparingTo(r.teg());
        // Le net actualisé au TEG doit redonner P − frais (définition RG-SIM-06).
        double monthly = Math.pow(r.teg().doubleValue() + 1, 1.0 / 12) - 1;
        double pv = 0;
        double discount = 1;
        for (Installment i : r.schedule()) {
            discount *= (1 + monthly);
            pv += i.totalDue().doubleValue() / discount;
        }
        assertThat(pv).isCloseTo(990000.0, within(1.0));
    }

    /** CA-SIM-03 : propriété sur 200 combinaisons (graine fixe) — somme exacte du capital. */
    @Test
    void caSim03_capitalAlwaysRepaidExactly() {
        Random rnd = new Random(20261217L);
        for (int trial = 0; trial < 200; trial++) {
            BigDecimal principal = BigDecimal.valueOf(10_000 + rnd.nextInt(49_990_000));
            String rate = BigDecimal.valueOf(rnd.nextInt(3001)).movePointLeft(4).toPlainString(); // 0..30 %
            int term = 1 + rnd.nextInt(60);
            AmortizationType type = AmortizationType.values()[rnd.nextInt(3)];
            int grace = rnd.nextInt(4);
            SimulationResponse r = AmortizationCalculator.compute(terms(
                    principal, rate, term, type, grace, BigDecimal.ZERO, "0.006", LocalDate.of(2026, 3, 15)));

            assertThat(sumCapital(r)).as("Σ capital essai %d", trial).isEqualByComparingTo(principal);
            assertThat(r.schedule().get(r.schedule().size() - 1).capitalRemainingEnd())
                    .as("capital final essai %d", trial).isEqualByComparingTo("0");
            assertThat(r.schedule()).hasSize(grace + term);
        }
    }

    /** CA-SIM-04 : 31 janvier + 1 mois → 28 février (29 en bissextile), ancre préservée. */
    @Test
    void caSim04_monthEndClampingKeepsAnchorDay() {
        SimulationResponse r = AmortizationCalculator.compute(terms(
                new BigDecimal("300000"), "0.12", 3, AmortizationType.ANNUITY, 0,
                BigDecimal.ZERO, "0", LocalDate.of(2026, 1, 31)));
        assertThat(r.schedule().get(1).dueDate()).isEqualTo(LocalDate.of(2026, 2, 28));
        assertThat(r.schedule().get(2).dueDate()).isEqualTo(LocalDate.of(2026, 3, 31));

        SimulationResponse leap = AmortizationCalculator.compute(terms(
                new BigDecimal("300000"), "0.12", 2, AmortizationType.ANNUITY, 0,
                BigDecimal.ZERO, "0", LocalDate.of(2024, 1, 31)));
        assertThat(leap.schedule().get(1).dueDate()).isEqualTo(LocalDate.of(2024, 2, 29));
    }

    /** CONSTANT_PRINCIPAL : capital constant, intérêts décroissants. */
    @Test
    void constantPrincipalDecreasingInterest() {
        SimulationResponse r = AmortizationCalculator.compute(terms(
                new BigDecimal("120000"), "0.12", 12, AmortizationType.CONSTANT_PRINCIPAL, 0,
                BigDecimal.ZERO, "0", LocalDate.of(2026, 2, 1)));
        assertThat(r.schedule().get(0).principalDue()).isEqualByComparingTo("10000");
        assertThat(r.schedule().get(0).interestDue()).isEqualByComparingTo("1200");
        assertThat(r.schedule().get(11).interestDue()).isEqualByComparingTo("100"); // restant 10 000 × 1 %
        assertThat(sumCapital(r)).isEqualByComparingTo("120000");
    }

    /** BULLET : intérêts seuls, capital à la dernière échéance. */
    @Test
    void bulletRepayCapitalAtMaturityOnly() {
        SimulationResponse r = AmortizationCalculator.compute(terms(
                new BigDecimal("500000"), "0.12", 4, AmortizationType.BULLET, 0,
                BigDecimal.ZERO, "0", LocalDate.of(2026, 2, 1)));
        assertThat(r.schedule().subList(0, 3)).allSatisfy(i ->
                assertThat(i.principalDue()).isEqualByComparingTo("0"));
        assertThat(r.schedule().get(3).principalDue()).isEqualByComparingTo("500000");
        assertThat(r.schedule().get(3).totalDue()).isEqualByComparingTo("505000");
    }

    /** RG-SIM-02 : pendant le différé, intérêts seuls ; amortissement ensuite. */
    @Test
    void gracePeriodInterestOnlyThenAmortizes() {
        SimulationResponse r = AmortizationCalculator.compute(terms(
                new BigDecimal("1000000"), "0.12", 12, AmortizationType.ANNUITY, 2,
                BigDecimal.ZERO, "0", LocalDate.of(2026, 3, 1)));
        assertThat(r.schedule()).hasSize(14);
        assertThat(r.schedule().get(0).principalDue()).isEqualByComparingTo("0");
        assertThat(r.schedule().get(0).totalDue()).isEqualByComparingTo("10000");
        assertThat(r.schedule().get(1).principalDue()).isEqualByComparingTo("0");
        assertThat(r.schedule().get(2).principalDue()).isEqualByComparingTo("78849");
        assertThat(sumCapital(r)).isEqualByComparingTo("1000000");
    }

    /** RG-SIM-04 : clamp des frais de dossier (min et max). */
    @Test
    void originationFeeIsClamped() {
        assertThat(AmortizationCalculator.originationFee(new BigDecimal("300000"),
                new BigDecimal("0.01"), new BigDecimal("5000"), new BigDecimal("50000"), 0))
                .isEqualByComparingTo("5000"); // 300 000 × 1 % = 3 000 < min
        assertThat(AmortizationCalculator.originationFee(new BigDecimal("10000000"),
                new BigDecimal("0.01"), new BigDecimal("5000"), new BigDecimal("50000"), 0))
                .isEqualByComparingTo("50000"); // 100 000 × 1 % = 100 000 > max
        assertThat(AmortizationCalculator.originationFee(new BigDecimal("1000000"),
                new BigDecimal("0.01"), new BigDecimal("5000"), new BigDecimal("50000"), 0))
                .isEqualByComparingTo("10000");
    }
}
