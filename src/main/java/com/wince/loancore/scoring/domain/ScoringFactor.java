package com.wince.loancore.scoring.domain;

/**
 * Interface pour un facteur de scoring.
 *Selon RG-SCO-09, la grille de scoring est implémentée selon le patron Strategy :
 * interface ScoringFactor, une classe par facteur, composition configurée par la version active.
 */
public interface ScoringFactor {

    /** Nom du facteur (affiché dans l'explicabilité). */
    String getName();

    /** Évalue le facteur sur la base des données d'entrée.
     * @param input Données d'entrée brutes
     * @return Résultat de l'évaluation (tranche, points, statut)
     */
    ScoreResult evaluate(Object input);

    /** Définit le type de donnée attendu pour ce facteur. */
    Class<?> getInputType();

    /** Vrai si le facteur est un knock-out (évalué en priorité). */
    default boolean isKnockOut() {
        return false;
    }
}

/** Aucun résultat intégré - utilisez com.wince.loancore.scoring.domain.ScoreResult à la place. */