CREATE TABLE IF NOT EXISTS fmz_inbox (
    subscriber_id VARCHAR(200) NOT NULL,
    message_id    VARCHAR(36) NOT NULL,
    processed_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (subscriber_id, message_id)
);
