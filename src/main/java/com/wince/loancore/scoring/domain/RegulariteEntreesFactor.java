package com.wince.loancore.scoring.domain;

import java.math.BigDecimal;

/** Facteur de scoring : Régularité des entrées (écart relatif, 6 mois). */
public class RegulariteEntreesFactor implements ScoringFactor {

    private static final int MAX_POINTS = 80;

    @Override
    public String getName() {
        return "Régularité des entrées";
    }

    @Override
    public Class<?> getInputType() {
        return BigDecimal.class;
    }

    @Override
    public ScoreResult evaluate(Object input) {
        BigDecimal ecart = (BigDecimal) input;
        int points;
        String tranche;

        if (ecart.compareTo(new BigDecimal("15")) <= 0) {
            points = 80;
            tranche = "≤ 15 %";
        } else if (ecart.compareTo(new BigDecimal("30")) <= 0) {
            points = 50;
            tranche = "≤ 30 %";
        } else if (ecart.compareTo(new BigDecimal("50")) <= 0) {
            points = 20;
            tranche = "≤ 50 %";
        } else {
            points = 0;
            tranche = "> 50 %";
        }

        return new ScoreResult().setPoints(points).setTranche(tranche);
    }
}