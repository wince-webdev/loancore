-- ============================================================================
-- V8 : Recouvrement avancé (L7) - tâches de recouvrement et relances.
--
-- collection_task : tâche assignée à un COLLECTOR (RG-COL-05), une seule
--                    tâche ouverte par prêt (index partiel = rejouable).
-- outbox_event   : table technique existante (V1) ; l'index partiel garantit
--                  qu'une relance de recouvrement n'est jamais dupliquée
--                  (RG-COL-04, RG-NTF-01).
-- ============================================================================

CREATE TABLE collection_task (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    loan_id         UUID NOT NULL REFERENCES loan (id),
    installment_id  UUID REFERENCES repayment_installment (id),
    assigned_to     UUID,
    priority        INT NOT NULL DEFAULT 5 CHECK (priority BETWEEN 1 AND 10),
    status          VARCHAR(20) NOT NULL DEFAULT 'OPEN'
        CHECK (status IN ('OPEN', 'IN_PROGRESS', 'PROMISE_TO_PAY', 'DONE')),
    promise_date    DATE,
    promise_amount  NUMERIC(19, 4),
    notes           TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    closed_at       TIMESTAMPTZ
);

CREATE INDEX ix_collection_task_loan ON collection_task (loan_id);
CREATE INDEX ix_collection_task_assigned ON collection_task (assigned_to, status);

-- Une seule tâche non terminée par prêt : rejouer le batch ne crée pas de doublon.
CREATE UNIQUE INDEX uq_collection_task_open_loan
    ON collection_task (loan_id) WHERE status <> 'DONE';

-- Déduplication des relances de recouvrement dans l'outbox transactionnelle.
CREATE UNIQUE INDEX uq_outbox_collection_dedupe
    ON outbox_event (aggregate_id, event_type) WHERE event_type LIKE 'COLLECTION_%';

-- Vivier des COLLECTOR pour l'assignation équitable (vide = tâche non assignée
-- jusqu'à affectation manuelle par un CREDIT_MANAGER).
INSERT INTO system_param (key, value, description) VALUES
    ('collector_pool', '',
     'Identifiants des COLLECTOR separes par des virgules - assignation equitable RG-COL-05')
ON CONFLICT (key) DO NOTHING;
