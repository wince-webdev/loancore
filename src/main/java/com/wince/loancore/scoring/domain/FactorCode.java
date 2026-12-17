package com.wince.loancore.scoring.domain;

/** Les 11 facteurs de la grille v1 (annexe B), total 1000 points. */
public enum FactorCode {
    DTI_AFTER("Taux d'endettement après prêt"),
    AVERAGE_BALANCE_RATIO("Solde moyen / échéance"),
    INCOME_REGULARITY("Régularité des entrées"),
    INSUFFICIENT_FUNDS_REFUSALS("Refus pour solde insuffisant"),
    INCOME_COHERENCE("Cohérence revenu déclaré / entrées"),
    EMPLOYMENT_TYPE("Type d'emploi"),
    SENIORITY("Ancienneté professionnelle"),
    REPAYMENT_HISTORY("Historique de remboursement LoanCore"),
    ACCOUNT_AGE("Ancienneté du compte"),
    AGE("Âge"),
    KYC_LEVEL("Niveau KYC");

    private final String label;

    FactorCode(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
