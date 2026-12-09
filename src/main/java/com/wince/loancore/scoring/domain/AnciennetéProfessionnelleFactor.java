package com.wince.loancore.scoring.domain;

import java.math.BigDecimal;

/** Facteur de scoring : Ancienneté professionnelle. */
public class AnciennetéProfessionnelleFactor implements ScoringFactor {

    private static final int MAX_POINTS = 70;

    @Override
    public String getName() {
        return "Ancienneté professionnelle";
    }

    @Override
    public Class<?> getInputType() {
        return Integer.class;
    }

    @Override
    public ScoreResult evaluate(Object input) {
        int annees = (Integer) input;
        int points;
        String tranche;

        if (annees >= 60) {
            points = 70;
            tranche = "≥ 60 mois";
        } else if (annees >= 24) {
            points = 50;
            tranche = "≥ 24 mois";
        } else if (annees >= 12) {
            points = 30;
            tranche = "≥ 12 mois";
        } else if (annees >= 6) {
            points = 15;
            tranche = "≥ 6 mois";
        } else {
            points = 5;
            tranche = "< 6 mois";
        }

        return new ScoreResult().setPoints(points).setTranche(tranche);
    }
}