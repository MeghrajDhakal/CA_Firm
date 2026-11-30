-- Client self-service linkage (ROLE_CLIENT) and transactional notification outbox.

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS client_id BIGINT REFERENCES clients(id);

CREATE INDEX IF NOT EXISTS idx_users_client_id ON users (client_id);

CREATE TABLE IF NOT EXISTS notification_outbox (
    id BIGSERIAL PRIMARY KEY,
    channel VARCHAR(30) NOT NULL,
    recipient TEXT NOT NULL,
    subject VARCHAR(180) NOT NULL,
    payload TEXT NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING',
    attempts INTEGER NOT NULL DEFAULT 0,
    last_error VARCHAR(300),
    reference_type VARCHAR(60),
    reference_id VARCHAR(64),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    sent_at TIMESTAMP WITH TIME ZONE
);

CREATE INDEX IF NOT EXISTS idx_outbox_status ON notification_outbox (status, created_at);
