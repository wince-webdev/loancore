package com.wince.loancore.scoring.domain;

/**
 * Stratégie d'évaluation d'un facteur (RG-SCO-09) : une classe par
 * facteur, composée par le moteur selon la version active de la grille.
 * Ajouter un facteur ne modifie ni le moteur ni les autres facteurs.
 */
public interface ScoringFactor {

    FactorCode code();

    /** Vrai si le facteur dépend du comportement FinCore (mode dégradé). */
    default boolean dependsOnBehavior() {
        return false;
    }

    FactorEvaluation evaluate(ScoringInputs inputs, ScorecardDefinition.FactorDef def);
}
