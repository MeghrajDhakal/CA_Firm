-- Auth fixes follow-up:
-- Track first sign-in activity and first-time MFA enrollment expiration deadline on users.

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS last_login_at TIMESTAMP WITH TIME ZONE,
    ADD COLUMN IF NOT EXISTS mfa_enrollment_expires_at TIMESTAMP WITH TIME ZONE;
