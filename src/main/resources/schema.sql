CREATE TABLE IF NOT EXISTS notification_task (
    id VARCHAR(36) PRIMARY KEY,
    scene VARCHAR(64) NOT NULL,
    vendor VARCHAR(64) NOT NULL,
    idempotency_key VARCHAR(255) NOT NULL UNIQUE,
    payload_fingerprint VARCHAR(64) NOT NULL,
    downstream_request_id VARCHAR(255) NOT NULL,
    payload CLOB NOT NULL,
    status VARCHAR(32) NOT NULL,
    attempt_count INT NOT NULL,
    query_attempt_count INT NOT NULL,
    compensation_attempt_count INT NOT NULL,
    max_attempts INT NOT NULL,
    next_action_at TIMESTAMP NULL,
    last_failure_category VARCHAR(64) NULL,
    last_error VARCHAR(1000) NULL,
    replay_batch_id VARCHAR(36) NULL,
    version BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL,
    updated_at TIMESTAMP NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_notification_task_next_action
    ON notification_task (next_action_at, id);

CREATE INDEX IF NOT EXISTS idx_notification_task_replay
    ON notification_task (vendor, status, updated_at, id);

CREATE TABLE IF NOT EXISTS demo_order (
    order_id VARCHAR(64) PRIMARY KEY,
    status VARCHAR(32) NOT NULL,
    failure_reason VARCHAR(255) NULL,
    compensation_key VARCHAR(255) NULL UNIQUE,
    version BIGINT NOT NULL,
    updated_at TIMESTAMP NOT NULL
);
