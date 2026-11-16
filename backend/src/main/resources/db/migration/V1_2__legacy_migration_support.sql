-- ============================================================================
-- V1.2: Legacy V1 Data Migration Support, Synthetic Index & Conflict Logging
-- ============================================================================

-- 1. Targeted Partial Unique Index for Synthetic Placeholder Addresses
-- Enforces strict 1:1 mapping between synthetic placeholder addresses and certificates
-- without constraining real recipients who may legitimately receive multiple certificates.
CREATE UNIQUE INDEX IF NOT EXISTS uq_certs_synthetic_placeholder
ON certificates (recipient_email)
WHERE recipient_email LIKE '%@unspecified.legacy.invalid';

-- 2. Migration Checkpoints Table
-- Tracks chunked keyset migration progression and restartability
CREATE TABLE IF NOT EXISTS migration_checkpoints (
    migration_name VARCHAR(50) PRIMARY KEY,
    last_source_id INT NOT NULL DEFAULT 0,
    records_processed INT NOT NULL DEFAULT 0,
    records_skipped INT NOT NULL DEFAULT 0,
    status VARCHAR(20) NOT NULL DEFAULT 'IN_PROGRESS',
    metadata_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

GRANT SELECT, INSERT, UPDATE, DELETE ON migration_checkpoints TO app_superadmin_user;

-- 3. Durable Conflict Logging in internal_security Schema
-- Persists data divergence records independently of rolling-back migration transactions
CREATE TABLE IF NOT EXISTS internal_security.migration_conflicts (
    conflict_id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    certificate_id VARCHAR(50) NOT NULL,
    source_pk INT NOT NULL,
    conflict_timestamp TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    differing_fields TEXT[] NOT NULL,
    source_payload JSONB NOT NULL,
    target_payload JSONB NOT NULL,
    failure_reason VARCHAR(255) NOT NULL
);

GRANT SELECT, INSERT, UPDATE, DELETE ON internal_security.migration_conflicts TO app_superadmin_user;
