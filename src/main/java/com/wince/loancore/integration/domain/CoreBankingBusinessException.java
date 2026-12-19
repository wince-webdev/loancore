package com.wince.loancore.integration.domain;

/**
 * Refus métier de FinCore (4xx) : l'issue est <strong>connue et définitive</strong>
 * (compte gelé 409, solde insuffisant 422…). À distinguer des pannes
 * techniques (5xx/timeout → issue inconnue, rejeu avec la même clé).
 */
public class CoreBankingBusinessException extends RuntimeException {

    private final int httpStatus;
    private final String coreCode;

    public CoreBankingBusinessException(int httpStatus, String coreCode, String detail) {
        super(detail);
        this.httpStatus = httpStatus;
        this.coreCode = coreCode;
    }

    public int httpStatus() {
        return httpStatus;
    }

    /** Code d'erreur renvoyé par FinCore (ex. ACCOUNT_NOT_ACTIVE), si présent. */
    public String coreCode() {
        return coreCode;
    }
}
