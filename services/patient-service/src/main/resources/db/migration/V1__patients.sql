CREATE TABLE patient (
    id                     UUID PRIMARY KEY,
    name                   VARCHAR(100) NOT NULL,
    email                  VARCHAR(254) NOT NULL UNIQUE,
    phone                  VARCHAR(20),
    gender                 VARCHAR(12),
    date_of_birth          DATE         NOT NULL,
    address                VARCHAR(255) NOT NULL,
    registered_date        DATE         NOT NULL,
    notes                  VARCHAR(1000),
    billing_status         VARCHAR(10)  NOT NULL,
    billing_account_number VARCHAR(20),
    created_at             TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at             TIMESTAMP WITH TIME ZONE NOT NULL,
    created_by             VARCHAR(254),
    updated_by             VARCHAR(254),
    version                BIGINT       NOT NULL DEFAULT 0
);
CREATE INDEX ix_patient_name ON patient (name);
CREATE INDEX ix_patient_registered ON patient (registered_date);

-- Events waiting to reach Kafka. Written in the same transaction as the patient change.
CREATE TABLE outbox_event (
    id           UUID PRIMARY KEY,
    event_key    VARCHAR(64)  NOT NULL,
    event_type   VARCHAR(30)  NOT NULL,
    payload      BYTEA        NOT NULL,
    created_at   TIMESTAMP WITH TIME ZONE NOT NULL,
    published_at TIMESTAMP WITH TIME ZONE,
    attempts     INTEGER      NOT NULL DEFAULT 0,
    last_error   VARCHAR(300)
);
CREATE INDEX ix_outbox_pending ON outbox_event (published_at, created_at);

-- Billing calls still to make (open the account on create, close it on delete).
CREATE TABLE billing_task (
    id              UUID PRIMARY KEY,
    patient_id      UUID         NOT NULL,
    action          VARCHAR(10)  NOT NULL,
    holder_name     VARCHAR(100) NOT NULL,
    holder_email    VARCHAR(254) NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    next_attempt_at TIMESTAMP WITH TIME ZONE NOT NULL,
    done_at         TIMESTAMP WITH TIME ZONE,
    attempts        INTEGER      NOT NULL DEFAULT 0,
    last_error      VARCHAR(300)
);
CREATE INDEX ix_billing_task_pending ON billing_task (done_at, next_attempt_at);
