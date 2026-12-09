CREATE TABLE loan_application (
    id BIGSERIAL PRIMARY KEY,
    reference VARCHAR(50) UNIQUE NOT NULL,
    customer_id UUID NOT NULL,
    product_id BIGINT NOT NULL,
    requested_amount NUMERIC(19,2) NOT NULL,
    requested_term_months INTEGER NOT NULL,
    purpose VARCHAR(255),
    disbursement_account_id VARCHAR(100),
    repayment_account_id VARCHAR(100),
    monthly_net_income NUMERIC(19,2),
    other_monthly_obligations NUMERIC(19,2),
    employment_type VARCHAR(50),
    employer_name VARCHAR(100),
    seniority_months INTEGER,
    kyc_level_snapshot VARCHAR(20) NOT NULL,
    birth_date_snapshot DATE,
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
    prepared_by VARCHAR(36),
    decided_by VARCHAR(36),
    decision VARCHAR(10),
    approved_amount NUMERIC(19,2),
    approved_term_months INTEGER,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    submitted_at TIMESTAMPTZ,
    decided_at TIMESTAMPTZ
);

CREATE INDEX idx_loan_application_customer_id ON loan_application(customer_id);
CREATE INDEX idx_loan_application_product_id ON loan_application(product_id);
CREATE INDEX idx_loan_application_status ON loan_application(status);
CREATE INDEX idx_loan_application_reference ON loan_application(reference);