package com.wince.loancore.scoring.domain;

/** Regroupement de constantes et utilitaires pour les facteurs de scoring. */
public interface ScoringFactors {

    /** Nom du facteur DTI. */
    String DTI = "Taux d'endettement après prêt";

    /** Nom du facteur Solde Moyen. */
    String SOLDE_MOYEN = "Solde moyen 6 mois / échéance totale";

    /** Nom du facteur Régularité. */
    String REGULARITE_ENTREES = "Régularité des entrées";

    /** Nom du facteur Refus. */
    String REFUS_SOLDE = "Refus pour solde insuffisant";

    /** Nom du facteur Cohérence. */
    String COHERENCE_REVENU = "Cohérence revenu déclaré / entrées constatées";

    /** Nom du facteur Type Emploi. */
    String TYPE_EMPLOI = "Type d'emploi";

    /** Nom facteur Ancienneté. */
    String ANCIENNETÉ_PRO = "Ancienneté professionnelle";

    /** Nom facteur Âge. */
    String ÂGE = "Âge";

    /** Nom facteur Niveau KYC. */
    String NIVEAU_KYC = "Niveau KYC";
}