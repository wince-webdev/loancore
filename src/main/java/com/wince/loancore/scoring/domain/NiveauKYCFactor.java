package com.wince.loancore.scoring.domain;

import java.math.BigDecimal;

/** Facteur de scoring : Niveau KYC. */
public class NiveauKYCFactor implements ScoringFactor {

    private static final int MAX_POINTS = 30;

    @Override
    public String getName() {
        return "Niveau KYC";
    }

    @Override
    public Class<?> getInputType() {
        return String.class;
    }

    @Override
    public ScoreResult evaluate(Object input) {
        String niveau = (String) input;
        int points;

        if (niveau != null && niveau.equals("LEVEL_3")) {
            points = 30;
        } else if (niveau != null && niveau.equals("LEVEL_2")) {
            points = 20;
        } else {
            points = 0;
        }

        return new ScoreResult().setPoints(points).setTranche(
            niveau != null && niveau.equals("LEVEL_3") ? "LEVEL_3" : (niveau != null && niveau.equals("LEVEL_2") ? "LEVEL_2" : "≤ LEVEL_1")
        );
    }
}