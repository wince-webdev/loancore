package com.wince.loancore.simulation.service;

import com.wince.loancore.simulation.domain.Installment;
import com.wince.loancore.simulation.domain.SimulationRequest;
import com.wince.loancore.simulation.domain.SimulationResponse;
import com.wince.loancore.shared.domain.Currency;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Service de simulation mathématique de crédit. */
@Service
public class SimulationService {

    private static final int CURRENCY_SCALE_XOF = 0;
    private static final RoundingMode ROUND_HALF_UP = RoundingMode.HALF_UP;

    /** ---------- Formule de l'annuité ---------- */
    /**
     * A = P × i / (1 − (1 + i)^(−n))
     * où i = taux_periodique (déjà divisé par 12 si annuel),
     * n = nombre d'échéances.
     * Retourne la mensualité arrondie à l'échelle de la devise.
     */
    public BigDecimal calculateAnnuity(BigDecimal principal, BigDecimal periodicRate, int periods) {
        // (1 + i)^n
        BigDecimal onePlusI = BigDecimal.ONE.add(periodicRate);
        BigDecimal onePlusIPowN = onePlusI.pow(periods);
        // 1 / (1 + i)^n
        BigDecimal reciprocal = BigDecimal.ONE.divide(onePlusIPowN, 8, ROUND_HALF_UP);
        // 1 − 1/(1+i)^n
        BigDecimal oneMinusRecip = BigDecimal.ONE.subtract(reciprocal);
        // P × i / (1 − 1/(1+i)^n)
        BigDecimal numerator = principal.multiply(periodicRate);
        BigDecimal annuity = numerator.divide(oneMinusRecip, 8, ROUND_HALF_UP);
        // Arrondir à l'échelle de la devise (0 pour XOF, 2 pour EUR/USD)
        int scale = Currency.XOF.scale(); // par défaut XOF
        return annuity.setScale(scale, ROUND_HALF_UP);
    }

    /** Taux periodique mensuel à partir du taux annuel nominal. */
    public BigDecimal periodicRate(BigDecimal annualRate) {
        return annualRate.divide(BigDecimal.valueOf(12), 8, ROUND_HALF_UP);
    }

    /** ---------- Tableau d'amortissement (ANNUITY) ---------- */
    public SimulationResponse simulate(SimulationRequest request) {
        BigDecimal principal = request.getCapital();
        BigDecimal annualRate = request.getTauxAnnuelNominal();
        int periods = request.getDureeMois();
        String type = request.getTypeAmortissement();
        int grace = request.getGracePeriodMonths();
        BigDecimal feesPercent = request.getFraisDossierPercent();
        BigDecimal insurancePercent = request.getAssuranceAnnualPercent();

        SimulationResponse response = new SimulationResponse();
        response.setCapital(principal);
        response.setTauxAnnuelNominal(annualRate);
        response.setDureeMois(periods);
        response.setTypeAmortissement(type);

        BigDecimal i = periodicRate(annualRate); // taux mensuel

        // Frais de dossier (unique, début)
        BigDecimal originationFee = BigDecimal.ZERO;
        if (feesPercent != null && !feesPercent.equals(BigDecimal.ZERO)) {
            originationFee = principal.multiply(feesPercent)
                    .divide(new BigDecimal("100"), CURRENCY_SCALE_XOF + 2, ROUND_HALF_UP);
        }

        // Mensualité de base (capital + intérêts), avant assurance/frais
        BigDecimal basePayment = calculateAnnuity(principal, i, periods);

        // Assurance mensuelle = P × taux_annuel_assurance / 12
        BigDecimal monthlyInsurance = BigDecimal.ZERO;
        if (insurancePercent != null && !insurancePercent.equals(BigDecimal.ZERO)) {
            monthlyInsurance = principal.multiply(insurancePercent)
                    .divide(BigDecimal.valueOf(12), 8, ROUND_HALF_UP);
        }

        // Générer le tableau d'amortissement
        List<Installment> schedule = new ArrayList<>();
        BigDecimal remainingCapital = principal;
        BigDecimal totalInterest = BigDecimal.ZERO;
        BigDecimal totalPrincipalPaid = BigDecimal.ZERO;

        // Date de première échéance : par défaut 1 mois après décaissement
        LocalDate dueDate = request.getFirstDueDate();
        if (dueDate == null) {
            dueDate = LocalDate.now().plusMonths(1);
        }

        for (int k = 1; k <= periods; k++) {
            Installment inst = new Installment();
            inst.setNumber(k);

            // Intérêt de période = capital_restant × i, arrondi à l'échelle devise
            BigDecimal interest = remainingCapital.multiply(i)
                    .setScale(Currency.XOF.scale(), ROUND_HALF_UP);

            BigDecimal principalPortion;
            BigDecimal feePortion = BigDecimal.ZERO;
            BigDecimal insurancePortion = monthlyInsurance;

            if ("ANNUITY".equals(type)) {
                // Portion capital = mensualité − intérêt
                principalPortion = basePayment.subtract(interest);
                // Première échéance : frais de dossier
                if (k == 1) {
                    feePortion = originationFee;
                }
            } else if ("CONSTANT_PRINCIPAL".equals(type)) {
                // Capital constant = principal / periods
                BigDecimal capitalPerPeriod = principal.divide(BigDecimal.valueOf(periods), 8, ROUND_HALF_UP);
                principalPortion = capitalPerPeriod;
                interest = remainingCapital.multiply(i)
                        .setScale(Currency.XOF.scale(), ROUND_HALF_UP);
            } else {
                // BULLET: uniquement intérêts périodiques, capital à l'échéance finale
                principalPortion = BigDecimal.ZERO;
                interest = remainingCapital.multiply(i)
                        .setScale(Currency.XOF.scale(), ROUND_HALF_UP);
            }

            // Pour ANNUITY : ajuster la dernière échéance pour solder exactement
            if ("ANNUITY".equals(type) && k == periods) {
                // S'assurer que la portion capital ne dépasse pas le restant
                if (principalPortion.compareTo(remainingCapital) > 0) {
                    principalPortion = remainingCapital;
                }
                // L'intérêt est déjà calculé sur remainingCapital avant soustraction
            }

            // Mise à jour du capital restant
            BigDecimal newRemaining = remainingCapital.subtract(principalPortion);
            // Si on est à la dernière échéance, s'assurer que remaining = 0
            if (k == periods) {
                newRemaining = BigDecimal.ZERO;
            }

            // Montant total de l'échéance
            BigDecimal totalDue = basePayment.add(insurancePortion).add(feePortion);
            // Pour la dernière échéance, ajuster par l'écartement
            if (k == periods) {
                BigDecimal capitalPaidSoFar = totalPrincipalPaid.add(principalPortion);
                BigDecimal discrepancy = principal.subtract(capitalPaidSoFar);
                totalDue = totalDue.add(discrepancy);
            }

            inst.setPrincipalDue(principalPortion);
            inst.setInterestDue(interest);
            inst.setInsuranceDue(insurancePortion);
            inst.setFeeDue(feePortion);
            inst.setTotalDue(totalDue.setScale(Currency.XOF.scale(), ROUND_HALF_UP));

            // Capital restant après ce paiement
            inst.setCapitalRemainingEnd(newRemaining);
            inst.setCapitalRemainingBegin(remainingCapital);

            // Mise à jour traçante
            remainingCapital = newRemaining;
            totalPrincipalPaid = totalPrincipalPaid.add(principalPortion);
            totalInterest = totalInterest.add(interest);

            inst.setStatus("PENDING");

            schedule.add(inst);

            // Date échéance suivante
            dueDate = dueDate.plusMonths(1);
        }

        response.setTableauAmortissement(schedule);

        // CalculsRésumé
        response.setTotalInterets(totalInterest);
        BigDecimal totalInterestAndFees = totalInterest.add(originationFee);
        response.setMontantTotalCredit(principal.add(totalInterestAndFees));
        // TEG approximation : taux nominal + frais + assurance effectifs
        BigDecimal teg = annualRate;
        if (feesPercent != null) {
            teg = teg.add(feesPercent.divide(new BigDecimal("100"), 8, ROUND_HALF_UP));
        }
        if (insurancePercent != null) {
            teg = teg.add(insurancePercent.divide(new BigDecimal("100"), 8, ROUND_HALF_UP));
        }
        response.setTeg(teg.setScale(8, ROUND_HALF_UP));

        // Date de fin : date de première échéance + (périodes - 1) mois
        LocalDate firstDue = (request.getFirstDueDate() != null) ? request.getFirstDueDate() : LocalDate.now().plusMonths(1);
        LocalDate dateFin = firstDue.plusMonths(periods - 1);
        response.setDateFin(dateFin);

        return response;
    }

    /** Simuler avec différé (grace_period_months). */
    public SimulationResponse simulateWithGrace(SimulationRequest request) {
        // Pour l'instant, renvoie la simulation normale
        // Le différé sera implémenté plus tard : pendant le différé, seuls intérêts dus
        return simulate(request);
    }

    /** Comparer jusqu'à 3 scénarios (RG-SIM-09). */
    public List<SimulationResponse> compare(List<SimulationRequest> scenarios) {
        List<SimulationResponse> results = new ArrayList<>();
        for (SimulationRequest sc : scenarios) {
            results.add(simulate(sc));
        }
        return results;
    }
}