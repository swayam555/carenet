CREATE SEQUENCE account_number_seq START WITH 1001;

CREATE TABLE billing_account (
    id             UUID PRIMARY KEY,
    patient_id     UUID         NOT NULL UNIQUE,
    account_number BIGINT       NOT NULL UNIQUE,
    holder_name    VARCHAR(100) NOT NULL,
    holder_email   VARCHAR(254) NOT NULL,
    status         VARCHAR(10)  NOT NULL,
    currency       VARCHAR(3)   NOT NULL,
    balance_minor  BIGINT       NOT NULL DEFAULT 0,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    closed_at      TIMESTAMP WITH TIME ZONE,
    version        BIGINT       NOT NULL DEFAULT 0
);

CREATE TABLE ledger_entry (
    id                  UUID PRIMARY KEY,
    account_id          UUID         NOT NULL REFERENCES billing_account (id),
    kind                VARCHAR(10)  NOT NULL,
    description         VARCHAR(200) NOT NULL,
    amount_minor        BIGINT       NOT NULL CHECK (amount_minor > 0),
    method              VARCHAR(20),
    reference           VARCHAR(100),
    idempotency_key     VARCHAR(100),
    balance_after_minor BIGINT       NOT NULL,
    created_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_ledger_idempotency UNIQUE (account_id, idempotency_key)
);

CREATE INDEX ix_ledger_account ON ledger_entry (account_id, created_at);
