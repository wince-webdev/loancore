package com.wince.loancore.reporting.domain;

/**
 * Classification du risque d'un prêt selon les jours de retard (RG-COL-03).
 * Le taux de provision n'est pas figé ici : il est lu dans
 * {@code system_param} ({@code provision_rate_<CLASSE>}) pour rester
 * paramétrable par l'ADMIN.
 */
public enum RiskClass {

    PERFORMING(0, 0),
    WATCH(1, 30),
    SUBSTANDARD(31, 60),
    DOUBTFUL(61, 90),
    LOSS(91, Integer.MAX_VALUE);

    private final int minDpd;
    private final int maxDpd;

    RiskClass(int minDpd, int maxDpd) {
        this.minDpd = minDpd;
        this.maxDpd = maxDpd;
    }

    public int minDpd() { return minDpd; }
    public int maxDpd() { return maxDpd; }

    /** Classe correspondant à un nombre de jours de retard. */
    public static RiskClass forDpd(int dpd) {
        for (RiskClass c : values()) {
            if (dpd >= c.minDpd && dpd <= c.maxDpd) {
                return c;
            }
        }
        return LOSS;
    }

    /** Clé du taux de provision dans {@code system_param} (V7). */
    public String provisionParamKey() {
        return "provision_rate_" + name();
    }

    /** Taux indicatif par défaut si le paramètre est absent (annexe du cahier). */
    public String defaultProvisionRate() {
        return switch (this) {
            case PERFORMING -> "0.01";
            case WATCH -> "0.05";
            case SUBSTANDARD -> "0.25";
            case DOUBTFUL -> "0.50";
            case LOSS -> "1.00";
        };
    }
}
