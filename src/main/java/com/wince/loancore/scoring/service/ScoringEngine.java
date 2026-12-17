package com.wince.loancore.scoring.service;

import com.wince.loancore.scoring.domain.FactorEvaluation;
import com.wince.loancore.scoring.domain.ScorecardDefinition;
import com.wince.loancore.scoring.domain.ScoringContext;
import com.wince.loancore.scoring.domain.ScoringFactor;
import com.wince.loancore.scoring.domain.ScoringFactors;
import com.wince.loancore.scoring.domain.ScoringInputs;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Moteur de scoring explicable (F-L5) : déterministe (RG-SCO-07,
 * CA-SCO-02), knock-outs d'abord (RG-SCO-01), grade A–E (RG-SCO-04),
 * recommandation (RG-SCO-05), mode dégradé (RG-SCO-08).
 * Pur (sans Spring ni base) : testable par tableaux de profils (CA-SCO-01).
 */
public class ScoringEngine {

    private final List<ScoringFactor> factors;

    public ScoringEngine(List<ScoringFactor> factors) {
        this.factors = List.copyOf(factors);
    }

    public ScoringEngine() {
        this(ScoringFactors.all());
    }

    /** Résultat complet d'une évaluation. */
    public record Outcome(
            int score,
            String grade,
            String recommendation,
            List<FactorEvaluation> evaluations,
            List<String> reasonCodes,
            List<String> knockouts,
            boolean degraded,
            BigDecimal debtToIncomeAfter) {
    }

    /**
     * @param requestedAmount     montant demandé
     * @param autoApprovalMax     plafond d'auto-approbation du produit (null = jamais)
     * @param maxEligibleAmount   capacité max au plafond DTI produit (null si indéterminée)
     */
    public Outcome evaluate(ScoringInputs inputs, ScorecardDefinition definition, ScoringContext context,
                            BigDecimal requestedAmount, BigDecimal autoApprovalMax,
                            BigDecimal maxEligibleAmount) {
        List<String> knockouts = KnockoutEvaluator.evaluate(context);
        boolean degraded = !inputs.behaviorAvailable();

        List<FactorEvaluation> evaluations = new ArrayList<>();
        int total = 0;
        for (ScoringFactor factor : factors) {
            ScorecardDefinition.FactorDef def = definition.factor(factor.code());
            FactorEvaluation evaluation = degraded && factor.dependsOnBehavior()
                    ? FactorEvaluation.unavailable(factor.code(), def.maxPoints())
                    : factor.evaluate(inputs, def);
            evaluations.add(evaluation);
            total += evaluation.points();
        }

        String grade = total >= 800 ? "A" : total >= 650 ? "B" : total >= 500 ? "C"
                : total >= 350 ? "D" : "E";

        boolean counterProposal = maxEligibleAmount != null
                && requestedAmount != null
                && requestedAmount.compareTo(maxEligibleAmount) > 0;

        String recommendation;
        if (!knockouts.isEmpty() || "E".equals(grade)) {
            recommendation = "AUTO_REJECT";
        } else if (degraded || counterProposal) {
            recommendation = "MANUAL_REVIEW";
        } else if (("A".equals(grade) || "B".equals(grade))
                && autoApprovalMax != null
                && requestedAmount != null
                && requestedAmount.compareTo(autoApprovalMax) <= 0) {
            recommendation = "AUTO_APPROVE";
        } else {
            recommendation = "MANUAL_REVIEW";
        }

        // Motifs principaux : les facteurs les plus faibles d'abord (RG-SCO-07).
        List<String> reasons = new ArrayList<>(knockouts);
        evaluations.stream()
                .sorted(Comparator.comparingInt(
                        (FactorEvaluation e) -> e.maxPoints() - e.points()).reversed())
                .limit(3)
                .forEach(e -> reasons.add(e.code() + " (" + e.points() + "/" + e.maxPoints()
                        + ") : " + e.band()));
        if (degraded) {
            reasons.add("DEGRADED-FINCORE");
        }
        if (counterProposal) {
            reasons.add("COUNTER_PROPOSAL");
        }
        if ("D".equals(grade) && knockouts.isEmpty()) {
            reasons.add("SUPERVISOR_REVIEW_REQUIRED");
        }

        return new Outcome(total, grade, recommendation, List.copyOf(evaluations),
                List.copyOf(reasons), knockouts, degraded, inputs.debtToIncomeAfter());
    }
}
