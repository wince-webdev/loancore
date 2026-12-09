package com.wince.loancore.scoring.domain;

import java.math.BigDecimal;

/** Facteur de scoring : Âge. */
public class ÂgeFactor implements ScoringFactor {

    private static final int MAX_POINTS = 30;

    @Override
    public String getName() {
        return "Âge";
    }

    @Override
    public Class<?> getInputType() {
        return Integer.class;
    }

    @Override
    public ScoreResult evaluate(Object input) {
        int age = (Integer) input;
        int points;

        if (age >= 25 && age <= 55) {
            points = 30;
        } else if (age >= 18 && age <= 24 || age >= 56 && age <= 65) {
            points = 15;
        } else {
            points = 0;
        }

        return new ScoreResult().setPoints(points).setTranche(
            age >= 25 && age <= 55 ? "25-55 ans" : (age >= 18 && age <= 65 ? "18-24 ou 56-65 ans" : "< 18 ou > 65")
        );
    }
}