-- =====================================================================
-- V6__create_loan_tables.sql
-- Phase L5 — prêt, échéancier persistant, sous-grand-livre (§7.3).
-- Le sous-grand-livre est immuable (trigger, §7.5) : le capital restant
-- ne bouge que par de nouvelles écritures, jamais par UPDATE.
-- =====================================================================

CREATE TABLE loan (
    id                        UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    loan_number               VARCHAR(30)   NOT NULL UNIQUE,
    application_id            UUID          NOT NULL UNIQUE REFERENCES loan_application(id),
    customer_id               UUID          NOT NULL,
    product_id                BIGINT        NOT NULL REFERENCES loan_product(id),
    principal                 NUMERIC(19,4) NOT NULL CHECK (principal > 0),
    currency                  VARCHAR(3)    NOT NULL,
    annual_nominal_rate       NUMERIC(12,8) NOT NULL,
    term_months               INT           NOT NULL CHECK (term_months >= 1),
    grace_period_months       INT           NOT NULL DEFAULT 0,
    first_due_date            DATE,
    maturity_date             DATE,
    fee_amount                NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (fee_amount >= 0),
    insurance_monthly         NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (insurance_monthly >= 0),
    teg                       NUMERIC(12,8),
    status                    VARCHAR(20)   NOT NULL DEFAULT 'CONTRACT_ISSUED'
        CHECK (status IN ('CONTRACT_ISSUED','SIGNED','DISBURSING','ACTIVE','DISBURSEMENT_FAILED',
                          'CLOSED','DEFAULTED','WRITTEN_OFF','RESCHEDULED','EXPIRED')),
    disbursement_account_id   UUID          NOT NULL,
    repayment_account_id      UUID          NOT NULL,
    disbursed_at              TIMESTAMPTZ,
    closed_at                 TIMESTAMPTZ,
    days_past_due             INT           NOT NULL DEFAULT 0 CHECK (days_past_due >= 0),
    risk_class                VARCHAR(20)   NOT NULL DEFAULT 'PERFORMING',
    outstanding_principal     NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (outstanding_principal >= 0),
    contract_sha256           VARCHAR(64),
    contract_path             VARCHAR(500),
    contract_valid_until      DATE,
    signed_at                 TIMESTAMPTZ,
    version                   BIGINT        NOT NULL DEFAULT 0,
    created_at                TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_loan_customer ON loan (customer_id);
CREATE INDEX ix_loan_status   ON loan (status);

CREATE TABLE repayment_installment (
    id                        UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    loan_id                   UUID          NOT NULL REFERENCES loan(id) ON DELETE CASCADE,
    number                    INT           NOT NULL CHECK (number >= 1),
    due_date                  DATE          NOT NULL,
    principal_due             NUMERIC(19,4) NOT NULL CHECK (principal_due >= 0),
    interest_due              NUMERIC(19,4) NOT NULL CHECK (interest_due >= 0),
    insurance_due             NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (insurance_due >= 0),
    fee_due                   NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (fee_due >= 0),
    penalty_due               NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (penalty_due >= 0),
    principal_paid            NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (principal_paid >= 0),
    interest_paid             NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (interest_paid >= 0),
    insurance_paid            NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (insurance_paid >= 0),
    penalty_paid              NUMERIC(19,4) NOT NULL DEFAULT 0 CHECK (penalty_paid >= 0),
    status                    VARCHAR(20)   NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','PARTIALLY_PAID','PAID','OVERDUE')),
    paid_at                   TIMESTAMPTZ,
    CONSTRAINT uq_installment_loan_number UNIQUE (loan_id, number)
);
CREATE INDEX ix_installment_loan_due ON repayment_installment (loan_id, due_date);

CREATE TABLE loan_ledger_entry (
    id                        BIGSERIAL PRIMARY KEY,
    loan_id                   UUID          NOT NULL REFERENCES loan(id) ON DELETE CASCADE,
    installment_id            UUID          REFERENCES repayment_installment(id),
    entry_type                VARCHAR(25)   NOT NULL
        CHECK (entry_type IN ('DISBURSEMENT','FEE','PRINCIPAL_PAYMENT','INTEREST_PAYMENT',
                              'INSURANCE_PAYMENT','PENALTY_ACCRUAL','PENALTY_PAYMENT','REVERSAL','WRITE_OFF')),
    direction                 VARCHAR(10)   NOT NULL CHECK (direction IN ('DEBIT','CREDIT')),
    amount                    NUMERIC(19,4) NOT NULL CHECK (amount > 0),
    balance_principal_after   NUMERIC(19,4) NOT NULL CHECK (balance_principal_after >= 0),
    fincore_posting_id        UUID,
    external_reference        VARCHAR(100),
    created_at                TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_ledger_loan_created ON loan_ledger_entry (loan_id, created_at);
CREATE INDEX ix_ledger_external_ref ON loan_ledger_entry (external_reference);

CREATE TRIGGER trg_loan_ledger_immutable
    BEFORE UPDATE OR DELETE ON loan_ledger_entry
    FOR EACH ROW EXECUTE FUNCTION reject_mutation();
