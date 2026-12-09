package com.wince.loancore.scoring.domain;

import java.math.BigDecimal;

/** Facteur de scoring : Taux d'endettement après prêt. */
public class DTIFactor implements ScoringFactor {

    private static final int MAX_POINTS = 250;

    @Override
    public String getName() {
        return "Taux d'endettement après prêt";
    }

    @Override
    public Class<?> getInputType() {
        return BigDecimal.class;
    }

    @Override
    public ScoreResult evaluate(Object input) {
        BigDecimal dti = (BigDecimal) input;
        int points;
        String tranche;

        if (dti.compareTo(new BigDecimal("15")) <= 0) {
            points = 250;
            tranche = "≤ 15 %";
        } else if (dti.compareTo(new BigDecimal("25")) <= 0) {
            points = 200;
            tranche = "> 15 % et ≤ 25 %";
        } else if (dti.compareTo(new BigDecimal("33")) <= 0) {
            points = 130;
            tranche = "> 25 % et ≤ 33 %";
        } else if (dti.compareTo(new BigDecimal("40")) <= 0) {
            points = 60;
            tranche = "> 33 % et ≤ 40 %";
        } else {
            points = 0;
            tranche = "> 40 %";
        }

        return new ScoreResult().setPoints(points).setTranche(tranche);
    }
}