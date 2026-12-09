package com.wince.loancore.scoring.domain;

import java.math.BigDecimal;

/** Facteur de scoring : Solde moyen 6 mois / échéance totale. */
public class SoldeMoyenFactor implements ScoringFactor {

    private static final int MAX_POINTS = 120;

    @Override
    public String getName() {
        return "Solde moyen 6 mois / échéance totale";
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

        if (ratio.compareTo(new BigDecimal("5")) >= 0) {
            points = 120;
            tranche = "≥ 5×";
        } else if (ratio.compareTo(new BigDecimal("3")) >= 0) {
            points = 90;
            tranche = "≥ 3×";
        } else if (ratio.compareTo(new BigDecimal("1.5")) >= 0) {
            points = 50;
            tranche = "≥ 1,5×";
        } else if (ratio.compareTo(new BigDecimal("0.5")) >= 0) {
            points = 20;
            tranche = "≥ 0,5×";
        } else {
            points = 0;
            tranche = "< 0,5×";
        }

        return new ScoreResult().setPoints(points).setTranche(tranche);
    }
}