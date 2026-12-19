package com.wince.loancore.repayment.domain;

/** Cycle de vie d'un paiement (RG-INT-05 : PENDING est un état rattrapable). */
public enum PaymentStatus {
    /** Intention enregistrée, appel FinCore en cours ou en attente de reprise. */
    PENDING,
    /** Posting FinCore exécuté et allocation appliquée au sous-grand-livre. */
    COMPLETED,
    /** Refus métier définitif de FinCore (aucune allocation). */
    FAILED,
    /** Contre-passé par un CREDIT_MANAGER : l'allocation a été annulée. */
    REVERSED
}
