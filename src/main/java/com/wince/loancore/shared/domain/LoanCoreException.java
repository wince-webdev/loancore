package com.wince.loancore.shared.domain;

import java.util.Map;

/**
 * Exception métier transverse de LoanCore : transporte un {@link ErrorCode}
 * (statut HTTP + code JSON) et un message explicatif en français.
 *
 * <p>Flux : un service lève {@code LoanCoreException} →
 * {@link com.wince.loancore.shared.api.GlobalExceptionHandler} l'intercepte →
 * le client reçoit un corps RFC 9457 correctement typé, sans stack trace.</p>
 *
 * <p>C'est une {@link RuntimeException} : une règle métier violée doit annuler
 * la transaction Spring (rollback par défaut sur unchecked).</p>
 */
public class LoanCoreException extends RuntimeException {

    private final ErrorCode errorCode;
    private final Map<String, Object> details;

    public LoanCoreException(ErrorCode errorCode, String detail) {
        this(errorCode, detail, Map.of());
    }

    /**
     * Variante avec détails structurés ajoutés au corps d'erreur
     * (ex. {@code requestedAmount}, {@code maxEligibleAmount}).
     */
    public LoanCoreException(ErrorCode errorCode, String detail, Map<String, Object> details) {
        super(detail);
        this.errorCode = errorCode;
        this.details = Map.copyOf(details);
    }

    public ErrorCode errorCode() {
        return errorCode;
    }

    /** Détails additionnels sérialisés dans les propriétés du ProblemDetail. */
    public Map<String, Object> details() {
        return details;
    }
}
