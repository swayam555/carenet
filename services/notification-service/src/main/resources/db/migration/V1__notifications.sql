CREATE TABLE notification (
    id          UUID PRIMARY KEY,
    event_id    VARCHAR(64)   NOT NULL UNIQUE,
    patient_id  VARCHAR(64)   NOT NULL,
    kind        VARCHAR(20)   NOT NULL,
    recipient   VARCHAR(254)  NOT NULL,
    subject     VARCHAR(200)  NOT NULL,
    body        VARCHAR(4000) NOT NULL,
    status      VARCHAR(10)   NOT NULL,
    attempts    INTEGER       NOT NULL DEFAULT 0,
    last_error  VARCHAR(300),
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    sent_at     TIMESTAMP WITH TIME ZONE
);
CREATE INDEX ix_notification_created ON notification (created_at);
CREATE INDEX ix_notification_status ON notification (status, attempts);
