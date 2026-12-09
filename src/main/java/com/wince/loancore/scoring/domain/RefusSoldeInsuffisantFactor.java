package com.wince.loancore.scoring.domain;

import java.math.BigDecimal;

/** Facteur de scoring : Refus pour solde insuffisant (6 mois). */
public class RefusSoldeInsuffisantFactor implements ScoringFactor {

    private static final int MAX_POINTS = 50;

    @Override
    public String getName() {
        return "Refus pour solde insuffisant";
    }

    @Override
    public Class<?> getInputType() {
        return Integer.class;
    }

    @Override
    public ScoreResult evaluate(Object input) {
        int refus = (Integer) input;
        int points;

        if (refus == 0) {
            points = 50;
        } else if (refus >= 1 && refus <= 2) {
            points = 25;
        } else {
            points = 0;
        }

        return new ScoreResult().setPoints(points).setTranche(refus == 0 ? "Aucun refus" : (refus <= 2 ? "1-2 refus" : "≥ 3 refus"));
    }
}