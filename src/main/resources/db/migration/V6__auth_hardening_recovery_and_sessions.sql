-- Auth hardening follow-up:
-- 1) Per-user session invalidation version & mandatory temporary password lifecycle columns
-- 2) Hashed single-use MFA recovery codes table

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS session_version BIGINT NOT NULL DEFAULT 1,
    ADD COLUMN IF NOT EXISTS must_change_password BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS temp_password_expires_at TIMESTAMP WITH TIME ZONE;

CREATE TABLE IF NOT EXISTS mfa_recovery_codes (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    code_hash VARCHAR(255) NOT NULL,
    used_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_mfa_recovery_codes_user_id
    ON mfa_recovery_codes (user_id);

CREATE INDEX IF NOT EXISTS idx_mfa_recovery_codes_lookup
    ON mfa_recovery_codes (user_id, code_hash)
    WHERE used_at IS NULL;
