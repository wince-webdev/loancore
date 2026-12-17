package com.wince.loancore.scoring.domain;

/**
 * Évaluation explicable d'un facteur : valeur d'entrée, tranche retenue,
 * points obtenus sur le maximum de la grille (RG-SCO-07).
 */
public record FactorEvaluation(
        FactorCode code,
        String inputValue,
        String band,
        int points,
        int maxPoints,
        boolean unavailable) {

    public static FactorEvaluation unavailable(FactorCode code, int maxPoints) {
        return new FactorEvaluation(code, "UNAVAILABLE", "donnée FinCore indisponible", 0, maxPoints, true);
    }
}
