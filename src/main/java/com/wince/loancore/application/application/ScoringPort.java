package com.wince.loancore.application.application;

import java.util.UUID;

/**
 * Port de déclenchement du scoring automatique à la soumission (RG-APP-04).
 * Implémenté par le module scoring en L4 ; {@code ApplicationService}
 * ne dépend que de cette interface.
 */
public interface ScoringPort {

    /** Score une demande SUBMITTED et applique la transition du workflow. Ne lève pas en mode dégradé. */
    void onSubmitted(UUID applicationId);
}
