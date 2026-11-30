-- Security hardening: widen encrypted PII columns, add HMAC blind indexes,
-- TOTP MFA columns on users, and immutable audit_events ledger.

ALTER TABLE clients
    ALTER COLUMN name TYPE TEXT,
    ALTER COLUMN pan TYPE TEXT,
    ALTER COLUMN gstin TYPE TEXT,
    ALTER COLUMN phone TYPE TEXT,
    ALTER COLUMN email TYPE TEXT,
    ADD COLUMN IF NOT EXISTS pan_hmac VARCHAR(64),
    ADD COLUMN IF NOT EXISTS phone_hmac VARCHAR(64);

CREATE INDEX IF NOT EXISTS idx_clients_pan_hmac ON clients (pan_hmac);

ALTER TABLE consultations
    ALTER COLUMN client_name TYPE TEXT,
    ALTER COLUMN client_phone TYPE TEXT,
    ALTER COLUMN notes TYPE TEXT,
    ADD COLUMN IF NOT EXISTS phone_hmac VARCHAR(64);

ALTER TABLE quick_callbacks
    ALTER COLUMN name TYPE TEXT,
    ALTER COLUMN phone TYPE TEXT,
    ADD COLUMN IF NOT EXISTS phone_hmac VARCHAR(64);

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS mfa_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS totp_secret TEXT;

CREATE TABLE IF NOT EXISTS audit_events (
    id BIGSERIAL PRIMARY KEY,
    occurred_at_ist TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    actor_username VARCHAR(80),
    actor_role VARCHAR(60),
    ip_hash VARCHAR(64),
    action VARCHAR(80) NOT NULL,
    resource_type VARCHAR(60) NOT NULL,
    resource_id VARCHAR(120),
    outcome VARCHAR(30) NOT NULL,
    details VARCHAR(500)
);

CREATE INDEX IF NOT EXISTS idx_audit_events_occurred ON audit_events (occurred_at_ist DESC);
CREATE INDEX IF NOT EXISTS idx_audit_events_actor ON audit_events (actor_username);
