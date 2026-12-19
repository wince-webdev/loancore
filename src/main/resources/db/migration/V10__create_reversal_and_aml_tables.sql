-- ============================================================================
-- V10 : Contre-passation d'un paiement et alertes AML crédit (L9).
--
-- payment_reversal : une contre-passation par paiement (UNIQUE), statut
--                     PENDING/COMPLETED/FAILED pour le protocole 3 temps
--                     (intention -> FinCore -> application, RG-INT-04).
-- aml_alert         : alertes LOAN-AML-001/002/003 consultables par
--                     CREDIT_MANAGER, ADMIN et AUDITOR (RG-AML-01).
-- ============================================================================

-- Un paiement contre-passé n'est plus « COMPLETED » : il sort des rapports
-- d'encaissements, sans perdre sa trace.
ALTER TABLE payment DROP CONSTRAINT ck_payment_status;
ALTER TABLE payment ADD CONSTRAINT ck_payment_status
    CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED', 'REVERSED'));

CREATE TABLE payment_reversal (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    payment_id         UUID NOT NULL UNIQUE REFERENCES payment (id),
    reason             TEXT NOT NULL,
    status             VARCHAR(16) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED')),
    reversed_by        UUID,
    fincore_posting_id UUID,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at       TIMESTAMPTZ
);

CREATE TABLE aml_alert (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    rule_code   VARCHAR(30) NOT NULL,
    customer_id UUID NOT NULL,
    loan_id     UUID NOT NULL REFERENCES loan (id),
    payment_id  UUID,
    severity    VARCHAR(16) NOT NULL DEFAULT 'MEDIUM'
        CHECK (severity IN ('LOW', 'MEDIUM', 'HIGH')),
    status      VARCHAR(16) NOT NULL DEFAULT 'OPEN'
        CHECK (status IN ('OPEN', 'REVIEWED', 'DISMISSED')),
    details     TEXT,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    -- Une alerte par règle et par prêt : un rejeu ne crée pas de doublon.
    CONSTRAINT uq_aml_alert_rule_loan UNIQUE (rule_code, loan_id)
);

CREATE INDEX ix_aml_alert_customer ON aml_alert (customer_id);
CREATE INDEX ix_aml_alert_status ON aml_alert (status);
