package com.wince.loancore.scoring.domain;

import java.math.BigDecimal;

/** Facteur de scoring : Type d'emploi. */
public class TypeEmploymentFactor implements ScoringFactor {

    private static final int MAX_POINTS = 80;

    @Override
    public String getName() {
        return "Type d'emploi";
    }

    @Override
    public Class<?> getInputType() {
        return String.class;
    }

    @Override
    public ScoreResult evaluate(Object input) {
        String type = (String) input;
        int points;
        String tranche;

        if (type != null) {
            switch (type) {
                case "Fonction publique / CDI":
                    points = 80;
                    tranche = "Fonction publique / CDI";
                    break;
                case "CDD":
                    points = 50;
                    tranche = "CDD";
                    break;
                case "Indépendant formel":
                case "Indépendant informel":
                    points = 25;
                    tranche = "Indépendant";
                    break;
                default:
                    points = 0;
                    tranche = "Autre";
            }
        } else {
            points = 0;
            tranche = "Inconnu";
        }

        return new ScoreResult().setPoints(points).setTranche(tranche);
    }
}