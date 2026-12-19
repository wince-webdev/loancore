-- ============================================================================
-- V9 : Remboursement anticipé et rééchelonnement (L8 - F-L9).
--
-- restructured        : marque un prêt rééchelonné pour les rapports de risque
--                       (RG-RES-01) ; la condition est figée sur le prêt.
-- early_repayment     : trace le mode (total / réduction de durée / d'échéance)
--                       d'un remboursement anticipé, UNE ligne par paiement
--                       (rejeu idempotent, RG-EAR-03).
-- loan_reschedule     : historique des rééchelonnements (ancien et nouvel
--                       échéancier liés au même prêt, RG-RES-01).
-- ============================================================================

ALTER TABLE loan ADD COLUMN restructured BOOLEAN NOT NULL DEFAULT false;

CREATE TABLE early_repayment (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    payment_id   UUID NOT NULL UNIQUE REFERENCES payment (id),
    mode         VARCHAR(20) NOT NULL
        CHECK (mode IN ('FULL', 'REDUCE_TERM', 'REDUCE_INSTALLMENT')),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE loan_reschedule (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    loan_id             UUID NOT NULL REFERENCES loan (id),
    reason              TEXT NOT NULL,
    previous_term_months INT NOT NULL,
    new_term_months     INT NOT NULL,
    previous_rate       NUMERIC(12, 8) NOT NULL,
    new_rate            NUMERIC(12, 8) NOT NULL,
    created_by          UUID,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_loan_reschedule_loan ON loan_reschedule (loan_id);
