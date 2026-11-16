-- V1_4__platform_admin_mfa_and_security.sql
-- Milestone 6.5: Platform Admin Security Hardening (MFA, Brute Force Lockouts, Token Versioning, Recovery Codes)

ALTER TABLE platform_admins
    ADD COLUMN failed_login_attempts INT NOT NULL DEFAULT 0,
    ADD COLUMN login_lockout_until TIMESTAMPTZ,
    ADD COLUMN failed_mfa_attempts INT NOT NULL DEFAULT 0,
    ADD COLUMN mfa_lockout_until TIMESTAMPTZ,
    ADD COLUMN last_totp_timestep BIGINT,
    ADD COLUMN token_version INT NOT NULL DEFAULT 1,
    ADD COLUMN recovery_codes_json JSONB;

-- Index for efficient token version and active status checks
CREATE INDEX idx_platform_admins_auth_lookup ON platform_admins (id, is_active, token_version);
