-- =====================================================================
-- V1__init_technical_schema.sql
-- Phase L1 — socle technique de LoanCore.
--
-- Ces tables sont TRANSVERSES (idempotence, outbox, audit, batchs) et
-- seront utilisées dès les prochaines phases. Le schéma métier (produits,
-- demandes, prêts, échéances, sous-grand-livre…) arrive par V2+.
--
-- Rappel : une migration appliquée ne se modifie JAMAIS. Toute évolution
-- passe par V2, V3, etc.
-- =====================================================================

-- ── Batchs planifiés : idempotence par (job, jour métier) ────────────
CREATE TABLE job_run (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    job_name      VARCHAR(100) NOT NULL,
    business_date DATE         NOT NULL,
    status        VARCHAR(20)  NOT NULL,
    started_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    ended_at      TIMESTAMPTZ,
    stats         JSONB,
    CONSTRAINT ck_job_run_status CHECK (status IN ('RUNNING', 'SUCCESS', 'FAILED')),
    CONSTRAINT uq_job_run UNIQUE (job_name, business_date)
);

-- ── Idempotence des POST sensibles (clé unique par utilisateur) ──────
CREATE TABLE idempotency_record (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID         NOT NULL,
    idempotency_key VARCHAR(64)  NOT NULL,
    request_hash    VARCHAR(64)  NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    response_body   JSONB,
    created_at      TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at      TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_idempotency_status
        CHECK (status IN ('IN_PROGRESS', 'COMPLETED', 'FAILED')),
    CONSTRAINT uq_idempotency UNIQUE (user_id, idempotency_key)
);
CREATE INDEX ix_idempotency_expires_at ON idempotency_record (expires_at);

-- ── Outbox transactionnelle (notifications, appels FinCore à rejouer) ─
CREATE TABLE outbox_event (
    id             UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    aggregate_type VARCHAR(50)  NOT NULL,
    aggregate_id   UUID         NOT NULL,
    event_type     VARCHAR(100) NOT NULL,
    payload        JSONB        NOT NULL,
    status         VARCHAR(20)  NOT NULL DEFAULT 'PENDING',
    attempts       INT          NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    processed_at   TIMESTAMPTZ,
    CONSTRAINT ck_outbox_status
        CHECK (status IN ('PENDING', 'PROCESSING', 'SENT', 'FAILED'))
);
CREATE INDEX ix_outbox_status_created ON outbox_event (status, created_at);

-- ── Piste d'audit (append-only ; triggers anti-UPDATE/DELETE en L9) ──
CREATE TABLE audit_log (
    id             BIGSERIAL PRIMARY KEY,
    action         VARCHAR(80)  NOT NULL,
    actor_id       UUID,
    actor_role     VARCHAR(30),
    entity_type    VARCHAR(60),
    entity_id      UUID,
    details        JSONB,
    correlation_id VARCHAR(64),
    ip_address     VARCHAR(45),
    occurred_at    TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_audit_occurred_at ON audit_log (occurred_at);
CREATE INDEX ix_audit_action ON audit_log (action);

COMMENT ON TABLE job_run IS 'Traitements planifiés — idempotence par (job_name, business_date) (RG-INT/§7.4).';
COMMENT ON TABLE idempotency_record IS 'Clés d idempotence des POST sensibles (RG-REP-01, RG-DSB-02).';
COMMENT ON TABLE outbox_event IS 'Outbox transactionnelle : notifications + appels FinCore à rejouer (RG-NTF-01).';
COMMENT ON TABLE audit_log IS 'Journal immuable des actions sensibles (RG-AUD-01).';
