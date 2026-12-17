package com.wince.loancore.simulation.service;

import com.wince.loancore.product.domain.AmortizationType;
import com.wince.loancore.simulation.domain.Installment;
import com.wince.loancore.simulation.domain.SimulationResponse;
import com.wince.loancore.simulation.domain.SimulationTerms;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Calculateur d'amortissement pur (sans Spring ni base) — phase L2/F-L3.
 *
 * <p>Formules détaillées et exemples chiffrés dans {@code docs/FORMULES.md}.
 * Conventions (RG-SIM-01..06) :</p>
 * <ul>
 *   <li>intérêt de période = capital restant × taux mensuel, arrondi
 *       {@code HALF_UP} à l'échelle de la devise ;</li>
 *   <li>la <strong>dernière échéance</strong> absorbe l'écart d'arrondi :
 *       Σ capital = principal exactement, capital final = 0 (RG-SIM-03) ;</li>
 *   <li>différé : pendant {@code gracePeriodMonths}, seuls intérêts
 *       (+ assurance) sont dus, le capital n'est pas amorti (RG-SIM-02) ;</li>
 *   <li>dates calculées depuis l'ancre {@code firstDueDate} par
 *       {@code plusMonths(k)} — le 31 jan. + 1 mois donne le 28/29 fév.,
 *       et + 2 mois redonne le 31 mars (RG-SIM-05 / CA-SIM-04) ;</li>
 *   <li>TEG par <strong>bisection</strong> à 1e-12 près sur le taux
 *       mensuel (RG-SIM-06) : {@code P − frais = Σ échéance_k / (1+r)^k},
 *       puis {@code TEG = (1+r)^12 − 1}. Le calcul interne en
 *       {@code double} est la seule dérogation autorisée (§3.2).</li>
 * </ul>
 */
public final class AmortizationCalculator {

    private static final MathContext MC = MathContext.DECIMAL64;
    private static final BigDecimal ZERO_FEE = BigDecimal.ZERO;

    private AmortizationCalculator() {
    }

    /** Calcule l'échéancier complet et le résumé pour des conditions résolues. */
    public static SimulationResponse compute(SimulationTerms t) {
        int scale = t.currency().scale();
        BigDecimal principal = round(t.principal(), scale);
        BigDecimal monthlyRate = t.annualNominalRate().divide(BigDecimal.valueOf(12), MC);
        BigDecimal monthlyInsurance = round(
                principal.multiply(t.insuranceAnnualPercent(), MC).divide(BigDecimal.valueOf(12), MC), scale);

        int grace = t.gracePeriodMonths();
        int term = t.termMonths();
        int totalRows = grace + term;

        BigDecimal annuity = t.amortizationType() == AmortizationType.ANNUITY
                ? annuity(principal, monthlyRate, term, scale) : null;
        BigDecimal constantCapital = t.amortizationType() == AmortizationType.CONSTANT_PRINCIPAL
                ? round(principal.divide(BigDecimal.valueOf(term), MC), scale) : null;

        List<Installment> schedule = new ArrayList<>(totalRows);
        BigDecimal remaining = principal;
        BigDecimal totalInterest = ZERO_FEE.setScale(scale);
        BigDecimal totalInsurance = ZERO_FEE.setScale(scale);

        for (int index = 0; index < totalRows; index++) {
            boolean inGrace = index < grace;
            boolean last = index == totalRows - 1;
            BigDecimal begin = remaining;
            BigDecimal interest = round(begin.multiply(monthlyRate, MC), scale);

            BigDecimal principalDue;
            if (inGrace) {
                principalDue = ZERO_FEE.setScale(scale);
            } else if (last) {
                // RG-SIM-03 : la dernière échéance solde exactement le capital.
                principalDue = remaining;
            } else {
                principalDue = switch (t.amortizationType()) {
                    case ANNUITY -> annuity.subtract(interest);
                    case CONSTANT_PRINCIPAL -> constantCapital;
                    case BULLET -> ZERO_FEE.setScale(scale);
                };
            }

            BigDecimal total = principalDue.add(interest).add(monthlyInsurance);
            remaining = remaining.subtract(principalDue);
            totalInterest = totalInterest.add(interest);
            totalInsurance = totalInsurance.add(monthlyInsurance);

            schedule.add(new Installment(
                    index + 1,
                    t.firstDueDate().plusMonths(index),
                    begin, interest, principalDue, monthlyInsurance,
                    ZERO_FEE.setScale(scale), round(total, scale), remaining));
        }

        BigDecimal fee = round(t.originationFee(), scale);
        BigDecimal teg = computeTeg(principal, fee, schedule);
        // Échéance courante : la 1re échéance d'amortissement (après différé).
        Installment regular = schedule.get(Math.min(grace, totalRows - 1));

        return new SimulationResponse(
                principal, t.annualNominalRate(), term, grace, t.amortizationType(), t.currency(),
                regular.totalDue(), fee, totalInterest, totalInsurance,
                totalInterest.add(totalInsurance).add(fee),
                principal.add(totalInterest).add(totalInsurance),
                teg, t.firstDueDate(), t.firstDueDate().plusMonths(totalRows - 1),
                List.copyOf(schedule));
    }

    /** Annuité constante (capital + intérêts), arrondie à l'échelle. RG-SIM-01. */
    static BigDecimal annuity(BigDecimal principal, BigDecimal monthlyRate, int periods, int scale) {
        if (monthlyRate.signum() == 0) {
            return round(principal.divide(BigDecimal.valueOf(periods), MC), scale);
        }
        // A = P·i / (1 − (1+i)^−n), calculé en DECIMAL64 puis arrondi.
        BigDecimal onePlusI = BigDecimal.ONE.add(monthlyRate);
        BigDecimal discount = BigDecimal.ONE.divide(onePlusI.pow(periods, MC), MC);
        BigDecimal a = principal.multiply(monthlyRate, MC)
                .divide(BigDecimal.ONE.subtract(discount), MC);
        return round(a, scale);
    }

    /**
     * TEG annuel par bisection (RG-SIM-06) : taux mensuel r tel que
     * {@code P − frais = Σ_k échéance_k / (1+r)^k}, TEG = (1+r)^12 − 1.
     */
    static BigDecimal computeTeg(BigDecimal principal, BigDecimal fee, List<Installment> schedule) {
        double net = principal.subtract(fee).doubleValue();
        double[] payments = schedule.stream().mapToDouble(i -> i.totalDue().doubleValue()).toArray();

        double lo = 0.0, hi = 1.0;
        while (presentValue(payments, hi) > net && hi < 64.0) {
            hi *= 2; // élargit la borne haute jusqu'à encadrer la racine
        }
        for (int i = 0; i < 200; i++) {
            double mid = (lo + hi) / 2;
            if (presentValue(payments, mid) > net) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        double monthly = (lo + hi) / 2;
        double annual = Math.pow(1 + monthly, 12) - 1;
        return BigDecimal.valueOf(annual).setScale(8, RoundingMode.HALF_UP);
    }

    private static double presentValue(double[] payments, double monthlyRate) {
        double pv = 0;
        double discount = 1.0;
        for (double p : payments) {
            discount *= (1 + monthlyRate);
            pv += p / discount;
        }
        return pv;
    }

    /** Frais de dossier : {@code clamp(P × %, min, max)} (RG-SIM-04). */
    public static BigDecimal originationFee(BigDecimal principal, BigDecimal percent,
                                              BigDecimal min, BigDecimal max, int scale) {
        BigDecimal fee = principal.multiply(percent == null ? BigDecimal.ZERO : percent, MC);
        if (min != null) {
            fee = fee.max(min);
        }
        if (max != null) {
            fee = fee.min(max);
        }
        return round(fee, scale);
    }

    static BigDecimal round(BigDecimal value, int scale) {
        return value.setScale(scale, RoundingMode.HALF_UP);
    }
}
