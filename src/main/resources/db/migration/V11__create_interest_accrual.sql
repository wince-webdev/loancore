-- ============================================================================
-- V11 : Courus d'intérêts quotidiens (L9 - RG-RPT-07, partie LoanCore).
--
-- Une ligne par prêt et par jour métier (UNIQUE) : le job de risque rejoué
-- ne peut pas compter deux fois le même jour. Le compte de courus n'est pas
-- comptabilisé dans FinCore (les comptes système dédiés n'existent pas dans
-- l'API interne) : c'est un indicateur de pilotage exposé par les rapports.
-- ============================================================================

CREATE TABLE interest_accrual (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    loan_id      UUID NOT NULL REFERENCES loan (id),
    accrual_date DATE NOT NULL,
    amount       NUMERIC(19, 4) NOT NULL CHECK (amount >= 0),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_interest_accrual_loan_date UNIQUE (loan_id, accrual_date)
);

CREATE INDEX ix_interest_accrual_loan ON interest_accrual (loan_id);
