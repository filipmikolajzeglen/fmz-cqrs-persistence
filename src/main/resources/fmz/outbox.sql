CREATE TABLE IF NOT EXISTS fmz_outbox (
    id              VARCHAR(36) PRIMARY KEY,
    topic           VARCHAR(200) NOT NULL,
    payload         TEXT NOT NULL,
    metadata_json   TEXT,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    available_at    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    attempts        INTEGER NOT NULL DEFAULT 0,
    lease_token     VARCHAR(36),
    last_error_type VARCHAR(512),
    sent_at         TIMESTAMP WITH TIME ZONE,
    failed_at       TIMESTAMP WITH TIME ZONE
);

CREATE INDEX IF NOT EXISTS fmz_outbox_due ON fmz_outbox (sent_at, failed_at, available_at, id);
