package com.wince.loancore.shared.domain;

/**
 * Codes d'erreur métier de LoanCore — table du §10 du cahier des charges.
 * Un seul endroit pour : le code JSON, le statut HTTP, le titre français et
 * l'URI de type RFC 9457.
 *
 * <p>Une {@code enum} est fermée : ajouter un code sans le documenter ici est
 * impossible, et le {@code switch} sur une enum force le compilateur à traiter
 * tous les cas.</p>
 */
public enum ErrorCode {

    // ── 400 ──────────────────────────────────────────────────────────────
    VALIDATION_FAILED(400, "Données invalides", "validation-failed"),
    AMOUNT_OUT_OF_RANGE(400, "Montant hors bornes du produit", "amount-out-of-range"),
    TERM_OUT_OF_RANGE(400, "Durée hors bornes du produit", "term-out-of-range"),
    IDEMPOTENCY_KEY_REQUIRED(400, "Clé d'idempotence manquante", "idempotency-key-required"),
    INVALID_AMOUNT_SCALE(400, "Échelle du montant invalide", "invalid-amount-scale"),

    // ── 401 / 403 / 404 ─────────────────────────────────────────────────
    UNAUTHENTICATED(401, "Authentification requise", "unauthenticated"),
    ACCESS_DENIED(403, "Accès refusé", "access-denied"),
    SEPARATION_OF_DUTIES_VIOLATION(403, "Séparation des tâches violée", "separation-of-duties-violation"),
    SUPERVISOR_APPROVAL_REQUIRED(403, "Approbation superviseur requise", "supervisor-approval-required"),
    RESOURCE_NOT_FOUND(404, "Ressource introuvable", "resource-not-found"),

    // ── 409 ──────────────────────────────────────────────────────────────
    ILLEGAL_STATE_TRANSITION(409, "Transition d'état illégale", "illegal-state-transition"),
    REQUEST_IN_PROGRESS(409, "Requête en cours de traitement", "request-in-progress"),
    ACTIVE_APPLICATION_EXISTS(409, "Demande active déjà existante", "active-application-exists"),

    // ── 422 ──────────────────────────────────────────────────────────────
    KYC_LEVEL_INSUFFICIENT(422, "Niveau KYC insuffisant", "kyc-level-insufficient"),
    DTI_EXCEEDED(422, "Taux d'endettement dépassé", "dti-exceeded"),
    USURY_CAP_EXCEEDED(422, "Taux d'usure dépassé", "usury-cap-exceeded"),
    IDEMPOTENCY_KEY_REUSED(422, "Clé d'idempotence réutilisée", "idempotency-key-reused"),
    INSUFFICIENT_FUNDS(422, "Solde insuffisant", "insufficient-funds"),

    // ── 503 ──────────────────────────────────────────────────────────────
    CORE_BANKING_UNAVAILABLE(503, "Système bancaire central indisponible", "core-banking-unavailable"),

    // ── 500 ──────────────────────────────────────────────────────────────
    LEDGER_INCONSISTENT(500, "Sous-grand-livre incohérent", "ledger-inconsistent"),
    INTERNAL_ERROR(500, "Erreur interne", "internal-error");

    /** Base des URI de type RFC 9457 (section « type » du corps d'erreur). */
    public static final String TYPE_BASE = "https://loancore.example/errors/";

    private final int httpStatus;
    private final String title;
    private final String slug;

    ErrorCode(int httpStatus, String title, String slug) {
        this.httpStatus = httpStatus;
        this.title = title;
        this.slug = slug;
    }

    /** Statut HTTP associé à ce code. */
    public int httpStatus() {
        return httpStatus;
    }

    /** Titre court en français (RFC 9457 « title »). */
    public String title() {
        return title;
    }

    /** URI de type lisible : {@code …/errors/insufficient-funds}. */
    public String type() {
        return TYPE_BASE + slug;
    }
}
