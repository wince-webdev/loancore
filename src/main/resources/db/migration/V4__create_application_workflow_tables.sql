-- =====================================================================
-- V4__create_application_workflow_tables.sql
-- Phase L3 — demande, documents, résultat de scoring (§7.2).
--
-- La table V2 était un prototype non conforme (BIGSERIAL, montants
-- NUMERIC(19,2), statuts en texte libre). Elle n'a jamais contenu de
-- données réelles (projet pré-1.0) : on la reconstruit proprement.
-- =====================================================================

DROP TABLE IF EXISTS loan_application CASCADE;

CREATE TABLE loan_application (
    id                        UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    reference                 VARCHAR(30)   NOT NULL UNIQUE,
    customer_id               UUID          NOT NULL,
    product_id                BIGINT        NOT NULL REFERENCES loan_product(id),
    requested_amount          NUMERIC(19,4) NOT NULL CHECK (requested_amount > 0),
    requested_term_months     INT           NOT NULL CHECK (requested_term_months >= 1),
    purpose                   VARCHAR(500),
    disbursement_account_id   UUID,
    repayment_account_id      UUID,
    monthly_net_income        NUMERIC(19,4) CHECK (monthly_net_income IS NULL OR monthly_net_income >= 0),
    other_monthly_obligations NUMERIC(19,4) CHECK (other_monthly_obligations IS NULL OR other_monthly_obligations >= 0),
    employment_type           VARCHAR(50),
    employer_name             VARCHAR(200),
    seniority_months          INT           CHECK (seniority_months IS NULL OR seniority_months >= 0),
    -- Instantané figé à la soumission (RG-APP-02) : NULL tant que DRAFT.
    kyc_level_snapshot        VARCHAR(20),
    birth_date_snapshot       DATE,
    status                    VARCHAR(20)   NOT NULL DEFAULT 'DRAFT'
        CHECK (status IN ('DRAFT','SUBMITTED','SCORED','AUTO_REJECTED','UNDER_REVIEW',
                          'NEEDS_INFO','APPROVED','REJECTED','EXPIRED')),
    prepared_by               UUID,
    proposed_decision         VARCHAR(10)   CHECK (proposed_decision IS NULL OR proposed_decision IN ('APPROVED','REJECTED')),
    proposed_amount           NUMERIC(19,4) CHECK (proposed_amount IS NULL OR proposed_amount > 0),
    proposed_term_months      INT           CHECK (proposed_term_months IS NULL OR proposed_term_months >= 1),
    decided_by                UUID,
    decision                  VARCHAR(10)   CHECK (decision IS NULL OR decision IN ('APPROVED','REJECTED')),
    decision_reason           TEXT,
    approved_amount           NUMERIC(19,4) CHECK (approved_amount IS NULL OR approved_amount > 0),
    approved_term_months      INT           CHECK (approved_term_months IS NULL OR approved_term_months >= 1),
    needs_info_at             TIMESTAMPTZ,
    created_at                TIMESTAMPTZ   NOT NULL DEFAULT now(),
    submitted_at              TIMESTAMPTZ,
    decided_at                TIMESTAMPTZ,
    CHECK (decided_by IS NULL OR prepared_by IS NULL OR decided_by <> prepared_by),
    CHECK (decision IS NULL OR (decision = 'APPROVED') OR (decision_reason IS NOT NULL AND btrim(decision_reason) <> ''))
);
CREATE INDEX ix_loan_application_customer ON loan_application (customer_id);
CREATE INDEX ix_loan_application_status   ON loan_application (status);
CREATE INDEX ix_loan_application_product  ON loan_application (product_id);

-- RG-APP-08 : une seule demande active par client et par produit (backstop base).
CREATE UNIQUE INDEX uq_loan_application_active
    ON loan_application (customer_id, product_id)
    WHERE status IN ('SUBMITTED','SCORED','UNDER_REVIEW','NEEDS_INFO');

-- ── Documents joints (RG-APP-03) ─────────────────────────────────────
CREATE TABLE application_document (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    application_id  UUID        NOT NULL REFERENCES loan_application(id) ON DELETE CASCADE,
    doc_type        VARCHAR(30) NOT NULL
        CHECK (doc_type IN ('ID_CARD','PAYSLIP','BANK_STATEMENT','EMPLOYMENT_CERTIFICATE','OTHER')),
    filename        VARCHAR(255) NOT NULL,
    content_type    VARCHAR(100) NOT NULL,
    size_bytes      BIGINT      NOT NULL CHECK (size_bytes > 0 AND size_bytes <= 5000000),
    sha256          VARCHAR(64) NOT NULL CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    storage_path    VARCHAR(500) NOT NULL,
    uploaded_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_application_document_application ON application_document (application_id);

-- ── Résultat de scoring immuable (§7.2, rempli en L4) ────────────────
CREATE TABLE scoring_result (
    id                    UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    application_id        UUID          NOT NULL REFERENCES loan_application(id) ON DELETE CASCADE,
    scorecard_version_id  UUID,
    score                 INT           NOT NULL CHECK (score BETWEEN 0 AND 1000),
    grade                 VARCHAR(1)    NOT NULL CHECK (grade IN ('A','B','C','D','E')),
    recommendation        VARCHAR(20)   NOT NULL
        CHECK (recommendation IN ('AUTO_APPROVE','MANUAL_REVIEW','AUTO_REJECT')),
    max_eligible_amount   NUMERIC(19,4),
    debt_to_income_after  NUMERIC(12,8),
    factors               JSONB         NOT NULL,
    reason_codes          JSONB         NOT NULL DEFAULT '[]'::jsonb,
    knockouts             JSONB         NOT NULL DEFAULT '[]'::jsonb,
    computed_at           TIMESTAMPTZ   NOT NULL DEFAULT now()
);
CREATE INDEX ix_scoring_result_application ON scoring_result (application_id, computed_at);

-- Immuabilité (§7.5) : aucun UPDATE/DELETE sur un résultat de scoring.
CREATE OR REPLACE FUNCTION reject_mutation() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION '% est immuable (append-only)', TG_TABLE_NAME;
END;
$$;
CREATE TRIGGER trg_scoring_result_immutable
    BEFORE UPDATE OR DELETE ON scoring_result
    FOR EACH ROW EXECUTE FUNCTION reject_mutation();
