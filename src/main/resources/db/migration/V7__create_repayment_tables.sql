-- ============================================================================
-- V7 : Remboursements, tentatives de recouvrement, instantanés de risque (L6).
--
-- payment            : enregistrement idempotent d'un paiement (RG-REP-01).
-- collection_attempt : tente d'auto-débit par échéance, jour J / J+1 / J+3 /
--                      J+7, clé unique `loan-{id}-inst-{n}-attempt-{k}` (RG-REP-04).
-- risk_snapshot      : instantané quotidien unique du portefeuille (RG-RPT-06).
--
-- job_run et outbox_event existent déjà (V1).
-- ============================================================================

CREATE TABLE payment (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    loan_id            UUID NOT NULL REFERENCES loan (id),
    idempotency_key    VARCHAR(64) NOT NULL,
    amount             NUMERIC(18, 4) NOT NULL CHECK (amount > 0),
    channel            VARCHAR(32) NOT NULL,
    status             VARCHAR(16) NOT NULL,
    allocation         TEXT,
    fincore_posting_id UUID,
    paid_by            UUID,
    failure_reason     VARCHAR(255),
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at       TIMESTAMPTZ,
    CONSTRAINT uq_payment_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT ck_payment_channel
        CHECK (channel IN ('MANUAL', 'AUTO_DEBIT', 'EARLY_REPAYMENT', 'THIRD_PARTY')),
    CONSTRAINT ck_payment_status
        CHECK (status IN ('PENDING', 'COMPLETED', 'FAILED'))
);

CREATE INDEX ix_payment_loan_id ON payment (loan_id);

CREATE TABLE collection_attempt (
    id                 UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    loan_id            UUID NOT NULL REFERENCES loan (id),
    installment_id     UUID NOT NULL REFERENCES repayment_installment (id),
    attempt_number     INT NOT NULL CHECK (attempt_number BETWEEN 1 AND 4),
    attempt_date       DATE NOT NULL,
    idempotency_key    VARCHAR(96) NOT NULL,
    result             VARCHAR(32) NOT NULL,
    amount             NUMERIC(18, 4),
    fincore_posting_id UUID,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_collection_attempt_key UNIQUE (idempotency_key),
    CONSTRAINT uq_collection_attempt_slot UNIQUE (installment_id, attempt_date),
    CONSTRAINT ck_collection_attempt_result
        CHECK (result IN ('SUCCESS', 'INSUFFICIENT_FUNDS', 'ACCOUNT_BLOCKED', 'TECHNICAL_ERROR'))
);

CREATE INDEX ix_collection_attempt_loan_id ON collection_attempt (loan_id);

CREATE TABLE risk_snapshot (
    id               UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    snapshot_date    DATE NOT NULL,
    total_outstanding NUMERIC(18, 4) NOT NULL DEFAULT 0,
    active_loans     INT NOT NULL DEFAULT 0,
    defaulted_loans  INT NOT NULL DEFAULT 0,
    par30            NUMERIC(9, 6) NOT NULL DEFAULT 0 CHECK (par30 >= 0 AND par30 <= 1),
    par90            NUMERIC(9, 6) NOT NULL DEFAULT 0 CHECK (par90 >= 0 AND par90 <= 1),
    provisions       NUMERIC(18, 4) NOT NULL DEFAULT 0,
    by_class         TEXT,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_risk_snapshot_date UNIQUE (snapshot_date)
);

-- Taux de provision par classe de risque (RG-RPT-04) : 1/5/25/50/100 %.
INSERT INTO system_param (key, value, description) VALUES
    ('provision_rate_PERFORMING',  '0.01',  'Provision classe PERFORMING (RG-RPT-04)'),
    ('provision_rate_WATCH',       '0.05',  'Provision classe WATCH (RG-RPT-04)'),
    ('provision_rate_SUBSTANDARD', '0.25',  'Provision classe SUBSTANDARD (RG-RPT-04)'),
    ('provision_rate_DOUBTFUL',    '0.50',  'Provision classe DOUBTFUL (RG-RPT-04)'),
    ('provision_rate_LOSS',        '1.00',  'Provision classe LOSS (RG-RPT-04)')
ON CONFLICT (key) DO NOTHING;
