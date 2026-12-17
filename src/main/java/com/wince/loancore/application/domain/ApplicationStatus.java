package com.wince.loancore.application.domain;

import com.wince.loancore.shared.domain.ErrorCode;
import com.wince.loancore.shared.domain.LoanCoreException;
import java.util.EnumSet;
import java.util.Set;

/**
 * Machine à états de la demande (§5.3), côté demande uniquement.
 * Toute transition hors de cette table lève {@code ILLEGAL_STATE_TRANSITION} (RG-APP-09).
 *
 * <pre>
 * DRAFT → SUBMITTED → SCORED → AUTO_REJECTED | UNDER_REVIEW | APPROVED
 *                     UNDER_REVIEW ⇄ NEEDS_INFO
 *                     UNDER_REVIEW → APPROVED | REJECTED
 * DRAFT|NEEDS_INFO → EXPIRED (NEEDS_INFO sans réponse &gt; 15 jours, RG-APP-07)
 * </pre>
 */
public enum ApplicationStatus {
    DRAFT(Set.of("SUBMITTED", "EXPIRED")),
    SUBMITTED(Set.of("SCORED", "UNDER_REVIEW", "NEEDS_INFO")),
    SCORED(Set.of("AUTO_REJECTED", "UNDER_REVIEW", "APPROVED", "NEEDS_INFO")),
    AUTO_REJECTED(Set.of()),
    UNDER_REVIEW(Set.of("NEEDS_INFO", "APPROVED", "REJECTED")),
    NEEDS_INFO(Set.of("UNDER_REVIEW", "EXPIRED")),
    APPROVED(Set.of()),
    REJECTED(Set.of()),
    EXPIRED(Set.of());

    private final Set<String> allowedTargets;

    ApplicationStatus(Set<String> allowedTargets) {
        this.allowedTargets = allowedTargets;
    }

    public boolean canTransitionTo(ApplicationStatus target) {
        return allowedTargets.contains(target.name());
    }

    /** Statuts « actifs » : une seule demande active par client/produit (RG-APP-08). */
    public boolean isActive() {
        return this == SUBMITTED || this == SCORED || this == UNDER_REVIEW || this == NEEDS_INFO;
    }

    /** Vérifie puis retourne la cible ; sinon exception métier 409. */
    public ApplicationStatus requireTransitionTo(ApplicationStatus target, String reference) {
        if (!canTransitionTo(target)) {
            throw new LoanCoreException(ErrorCode.ILLEGAL_STATE_TRANSITION,
                    "Transition illégale de " + this + " vers " + target
                            + " pour la demande " + reference + ".",
                    java.util.Map.of("fromStatus", name(), "toStatus", target.name()));
        }
        return target;
    }

    /** Ensemble utilisé par l'index partiel d'unicité (V4) et les requêtes. */
    public static Set<ApplicationStatus> activeStatuses() {
        return EnumSet.of(SUBMITTED, SCORED, UNDER_REVIEW, NEEDS_INFO);
    }
}
