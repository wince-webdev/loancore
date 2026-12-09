package com.wince.loancore.scoring.domain;

import java.math.BigDecimal;

/** Facteur de scoring : Cohérence revenu déclaré / entrées constatées. */
public class CohérenceRevenuFactor implements ScoringFactor {

    private static final int MAX_POINTS = 100;

    @Override
    public String getName() {
        return "Cohérence revenu déclaré / entrées constatées";
    }

    @Override
    public Class<?> getInputType() {
        return BigDecimal.class;
    }

    @Override
    public ScoreResult evaluate(Object input) {
        BigDecimal ratio = (BigDecimal) input;
        int points;
        String tranche;

        if (ratio.compareTo(new BigDecimal("0.9")) >= 0) {
            points = 100;
            tranche = "ratio ≥ 0,9";
        } else if (ratio.compareTo(new BigDecimal("0.7")) >= 0) {
            points = 60;
            tranche = "ratio ≥ 0,7";
        } else if (ratio.compareTo(new BigDecimal("0.5")) >= 0) {
            points = 20;
            tranche = "ratio ≥ 0,5";
        } else {
            points = 0;
            tranche = "< 0,5";
        }

        return new ScoreResult().setPoints(points).setTranche(tranche);
    }
}