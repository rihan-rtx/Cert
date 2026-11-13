-- Flyway Migration: V1_0__init_v2_baseline.sql
-- Target Database: PostgreSQL 15+
-- Authoritative Schema & Security Blueprint: V2_UPDATE_PLAN.md (v2.1.0-FROZEN)

-- Ensure Required Database Roles Exist
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'app_tenant_user') THEN
        CREATE ROLE app_tenant_user WITH LOGIN PASSWORD 'tenant_password';
    END IF;
    IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = 'app_superadmin_user') THEN
        CREATE ROLE app_superadmin_user WITH LOGIN PASSWORD 'superadmin_password';
    END IF;
END
$$;

-- Extensions
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";
CREATE EXTENSION IF NOT EXISTS "pgcrypto";

-- 1. Hardening Public Schema
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
REVOKE CREATE ON SCHEMA public FROM app_tenant_user;

-- 2. Segregated Internal Security Schema
CREATE SCHEMA IF NOT EXISTS internal_security;
REVOKE ALL ON SCHEMA internal_security FROM PUBLIC;
REVOKE ALL ON SCHEMA internal_security FROM app_tenant_user;
GRANT USAGE ON SCHEMA internal_security TO app_superadmin_user;

-- 3. HMAC Keys Table
CREATE TABLE IF NOT EXISTS internal_security.hmac_keys (
    key_name VARCHAR(50) PRIMARY KEY,
    secret_key VARCHAR(255) NOT NULL
);
REVOKE ALL ON TABLE internal_security.hmac_keys FROM PUBLIC;
REVOKE ALL ON TABLE internal_security.hmac_keys FROM app_tenant_user;
GRANT SELECT, INSERT, UPDATE ON TABLE internal_security.hmac_keys TO app_superadmin_user;

-- Seed default secret (can be updated by application configuration)
-- Default test secret hex: 0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
INSERT INTO internal_security.hmac_keys (key_name, secret_key)
VALUES ('tenant_hmac_secret', '0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef')
ON CONFLICT (key_name) DO NOTHING;

-- 4. Constant-Time Comparison Helper Function
CREATE OR REPLACE FUNCTION internal_security.constant_time_equals(a TEXT, b TEXT) 
RETURNS BOOLEAN 
LANGUAGE plpgsql 
IMMUTABLE STRICT 
SET search_path = pg_catalog, pg_temp
AS $$
DECLARE
    diff INT := 0;
    i INT;
BEGIN
    IF length(a) != length(b) THEN
        RETURN FALSE;
    END IF;
    FOR i IN 1..length(a) LOOP
        diff := diff | (ascii(substr(a, i, 1)) # ascii(substr(b, i, 1)));
    END LOOP;
    RETURN diff = 0;
END;
$$;
REVOKE ALL ON FUNCTION internal_security.constant_time_equals(TEXT, TEXT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION internal_security.constant_time_equals(TEXT, TEXT) TO app_tenant_user;
GRANT EXECUTE ON FUNCTION internal_security.constant_time_equals(TEXT, TEXT) TO app_superadmin_user;

-- 5. Hardened SECURITY DEFINER Tenant Context Verifier
CREATE OR REPLACE FUNCTION verify_tenant_context() 
RETURNS UUID 
LANGUAGE plpgsql 
SECURITY DEFINER 
SET search_path = internal_security, public, pg_catalog, pg_temp
AS $$
DECLARE
    v_tenant_id TEXT;
    v_signature TEXT;
    v_secret TEXT;
    v_expected_sig TEXT;
BEGIN
    v_tenant_id := current_setting('app.current_tenant_id', true);
    v_signature := current_setting('app.tenant_signature', true);

    IF v_tenant_id IS NULL OR v_tenant_id = '' OR v_signature IS NULL OR v_signature = '' THEN
        RETURN NULL;
    END IF;

    SELECT secret_key INTO v_secret FROM internal_security.hmac_keys WHERE key_name = 'tenant_hmac_secret';
    IF v_secret IS NULL THEN
        RETURN NULL;
    END IF;

    -- Explicit, canonical byte conversion matching the Java-side signer:
    -- Tenant ID: canonical lowercase trimmed UTF-8 bytes via convert_to()
    -- Secret Key: decoded from hex bytes via decode(v_secret, 'hex')
    v_expected_sig := encode(
        hmac(
            convert_to(lower(trim(v_tenant_id)), 'UTF8'),
            decode(v_secret, 'hex'),
            'sha256'
        ),
        'hex'
    );

    IF internal_security.constant_time_equals(v_signature, v_expected_sig) THEN
        RETURN v_tenant_id::UUID;
    ELSE
        RETURN NULL;
    END IF;
END;
$$;
REVOKE ALL ON FUNCTION verify_tenant_context() FROM PUBLIC;
GRANT EXECUTE ON FUNCTION verify_tenant_context() TO app_tenant_user;
GRANT EXECUTE ON FUNCTION verify_tenant_context() TO app_superadmin_user;

-- ============================================================================
-- 17 TABLES SPECIFICATION
-- ============================================================================

-- 1. PLATFORM_ADMINS (Segregated Super Admin Accounts)
CREATE TABLE platform_admins (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    email VARCHAR(255) UNIQUE NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    mfa_secret VARCHAR(255),
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    last_login_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 2. ORGANIZATIONS (Tenant Entities)
CREATE TABLE organizations (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    name VARCHAR(255) NOT NULL,
    slug VARCHAR(100) UNIQUE NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    settings_json JSONB NOT NULL DEFAULT '{"duplicate_policy": "STRICT", "allowed_domains": []}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 3. USERS (Tenant Scoped Members)
CREATE TABLE users (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    organization_id UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    email VARCHAR(255) UNIQUE NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(30) NOT NULL DEFAULT 'ISSUER', -- ORG_ADMIN, ISSUER
    status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    last_login_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_users_org ON users(organization_id);

-- 4. TEMPLATES
CREATE TABLE templates (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    organization_id UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    name VARCHAR(255) NOT NULL,
    current_version_id UUID,
    is_archived BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_templates_org ON templates(organization_id);

-- 5. TEMPLATE_VERSIONS (Immutable Versioned Layouts)
CREATE TABLE template_versions (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    organization_id UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    template_id UUID NOT NULL REFERENCES templates(id) ON DELETE CASCADE,
    version_number INT NOT NULL,
    background_file_url VARCHAR(512) NOT NULL,
    background_type VARCHAR(20) NOT NULL, -- PDF, PNG, JPG
    page_width INT NOT NULL DEFAULT 842,
    page_height INT NOT NULL DEFAULT 595,
    orientation VARCHAR(20) NOT NULL DEFAULT 'LANDSCAPE',
    layout_json JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_template_version UNIQUE (template_id, version_number)
);
CREATE INDEX idx_template_versions_org ON template_versions(organization_id);

-- 6. BATCH_JOBS
CREATE TABLE batch_jobs (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    organization_id UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    template_version_id UUID NOT NULL REFERENCES template_versions(id),
    status VARCHAR(30) NOT NULL DEFAULT 'QUEUED', -- QUEUED, PROCESSING, COMPLETED, FAILED, PARTIAL_FAILURE
    total_records INT NOT NULL DEFAULT 0,
    processed_records INT NOT NULL DEFAULT 0,
    successful_records INT NOT NULL DEFAULT 0,
    failed_records INT NOT NULL DEFAULT 0,
    credits_reserved NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    credits_charged NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    zip_file_url VARCHAR(512),
    zip_expires_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_batch_jobs_org ON batch_jobs(organization_id);

-- 7. JOB_TASKS (Worker Execution with Priority & Fencing)
CREATE TABLE job_tasks (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    organization_id UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    batch_job_id UUID NOT NULL REFERENCES batch_jobs(id) ON DELETE CASCADE,
    row_index INT NOT NULL,
    priority INT NOT NULL DEFAULT 0, -- 0=standard batch, 10=single issue, 20=manual retry
    row_data JSONB NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING', -- PENDING, PROCESSING, SUCCESS, SKIPPED_DUPLICATE, FAILED, DEAD_LETTER
    error_message TEXT,
    retry_count INT NOT NULL DEFAULT 0,
    max_retries INT NOT NULL DEFAULT 3,
    fence_token BIGINT NOT NULL DEFAULT 0,
    worker_id VARCHAR(64),
    last_heartbeat_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_job_tasks_org ON job_tasks(organization_id);
CREATE INDEX idx_job_tasks_queue ON job_tasks(status, priority DESC, created_at ASC) 
    WHERE status IN ('PENDING', 'PROCESSING');

-- 8. CERTIFICATES (Authoritative Issuance Records)
CREATE TABLE certificates (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    organization_id UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    template_version_id UUID NOT NULL REFERENCES template_versions(id),
    batch_job_id UUID REFERENCES batch_jobs(id) ON DELETE SET NULL,
    job_task_id UUID UNIQUE REFERENCES job_tasks(id) ON DELETE SET NULL,
    certificate_id VARCHAR(64) UNIQUE NOT NULL, -- e.g. CERT-1715421987654 or CERT-UUID
    recipient_name VARCHAR(255) NOT NULL,
    recipient_email VARCHAR(255) NOT NULL,
    course_name VARCHAR(255) NOT NULL,
    issue_date DATE NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE', -- ACTIVE, REVOKED, EXPIRED
    revocation_reason VARCHAR(512),
    custom_fields_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    idempotency_hash VARCHAR(64),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_certs_org ON certificates(organization_id);
CREATE INDEX idx_certs_email ON certificates(organization_id, recipient_email);
CREATE INDEX idx_certs_date ON certificates(organization_id, issue_date);

-- Configurable Partial Unique Index for Duplicate Prevention
CREATE UNIQUE INDEX uq_cert_configurable_idempotency 
ON certificates (organization_id, idempotency_hash) 
WHERE idempotency_hash IS NOT NULL AND status != 'REVOKED';

-- 9. WALLETS
CREATE TABLE wallets (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    organization_id UUID UNIQUE NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    available_balance NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    reserved_balance NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_positive_balance CHECK (available_balance >= 0),
    CONSTRAINT chk_positive_reserved CHECK (reserved_balance >= 0)
);

-- 10. WALLET_TRANSACTIONS (Strict Event-Specific Idempotency)
CREATE TABLE wallet_transactions (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    organization_id UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    wallet_id UUID NOT NULL REFERENCES wallets(id) ON DELETE CASCADE,
    idempotency_key VARCHAR(128) UNIQUE NOT NULL, -- e.g. "BATCH_HOLD:uuid", "BATCH_CHARGE:uuid", "PAYMENT:rzp_id"
    amount NUMERIC(12, 2) NOT NULL,
    type VARCHAR(30) NOT NULL, -- TOP_UP, HOLD, CHARGE, REFUND, BONUS
    reference_type VARCHAR(50) NOT NULL, -- RAZORPAY_PAYMENT, BATCH_JOB, MANUAL_ADJUSTMENT
    reference_id VARCHAR(100) NOT NULL,
    balance_after NUMERIC(12, 2) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_wallet_txns_org ON wallet_transactions(organization_id);

-- 11. PRICING_CONFIG (Dual Partial Indexes for Global vs Org Overrides)
CREATE TABLE pricing_config (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    organization_id UUID REFERENCES organizations(id) ON DELETE CASCADE,
    credential_type VARCHAR(50) NOT NULL, -- STANDARD, QR_VERIFIED, BADGE
    credit_cost NUMERIC(6, 2) NOT NULL DEFAULT 1.00,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE UNIQUE INDEX uq_pricing_global ON pricing_config (credential_type) 
WHERE organization_id IS NULL;
CREATE UNIQUE INDEX uq_pricing_org ON pricing_config (organization_id, credential_type) 
WHERE organization_id IS NOT NULL;

-- 12. CREDIT_PACKAGES
CREATE TABLE credit_packages (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    name VARCHAR(100) NOT NULL,
    credits NUMERIC(12, 2) NOT NULL,
    price_inr NUMERIC(12, 2) NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 13. PAYMENT_ORDERS
CREATE TABLE payment_orders (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    organization_id UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    credit_package_id UUID NOT NULL REFERENCES credit_packages(id),
    razorpay_order_id VARCHAR(100) UNIQUE NOT NULL,
    razorpay_payment_id VARCHAR(100) UNIQUE, -- Filled upon captured verification
    amount_inr NUMERIC(12, 2) NOT NULL,
    credits_awarded NUMERIC(12, 2) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'PENDING', -- PENDING, SUCCESS, FAILED
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_payment_orders_org ON payment_orders(organization_id);

-- 14. PROCESSED_WEBHOOKS (Webhook Idempotency Barrier)
CREATE TABLE processed_webhooks (
    webhook_id VARCHAR(128) PRIMARY KEY,
    source VARCHAR(50) NOT NULL, -- RAZORPAY, SES_SNS
    event_type VARCHAR(50) NOT NULL,
    payload JSONB NOT NULL,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

-- 15. EMAIL_OUTBOX (Transactional Outbox with Terminal Retention)
CREATE TABLE email_outbox (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    organization_id UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    certificate_id UUID NOT NULL REFERENCES certificates(id) ON DELETE CASCADE,
    recipient_email VARCHAR(255) NOT NULL,
    sender_identity VARCHAR(255) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING', -- PENDING, DISPATCHING, SENT, FAILED, CANCELLED
    provider_message_id VARCHAR(128),
    attempt_count INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL DEFAULT 5,
    fence_token BIGINT NOT NULL DEFAULT 0,
    worker_id VARCHAR(64),
    last_heartbeat_at TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    error_message TEXT,
    sent_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_email_outbox_queue ON email_outbox(status, next_attempt_at) 
    WHERE status IN ('PENDING', 'DISPATCHING');

-- 16. EMAIL_LOGS (SES Webhook Event Stream)
CREATE TABLE email_logs (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    organization_id UUID NOT NULL REFERENCES organizations(id) ON DELETE CASCADE,
    certificate_id UUID NOT NULL REFERENCES certificates(id) ON DELETE CASCADE,
    provider_message_id VARCHAR(128) NOT NULL,
    recipient_email VARCHAR(255) NOT NULL,
    event_type VARCHAR(30) NOT NULL, -- DELIVERED, BOUNCE, COMPLAINT, OPEN, CLICK
    metadata_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    event_timestamp TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_email_logs_msg ON email_logs(provider_message_id);

-- 17. AUDIT_LOGS
CREATE TABLE audit_logs (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    organization_id UUID REFERENCES organizations(id) ON DELETE CASCADE,
    user_id UUID,
    actor_type VARCHAR(30) NOT NULL, -- TENANT_USER, PLATFORM_ADMIN, SYSTEM
    action VARCHAR(100) NOT NULL,
    entity_type VARCHAR(50) NOT NULL,
    entity_id VARCHAR(100) NOT NULL,
    details_json JSONB NOT NULL DEFAULT '{}'::jsonb,
    ip_address VARCHAR(45),
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_audit_logs_org ON audit_logs(organization_id, created_at DESC);

-- ============================================================================
-- GRANTS & ROW-LEVEL SECURITY ENFORCEMENT
-- ============================================================================

-- Grant schema public access to roles
GRANT USAGE ON SCHEMA public TO app_tenant_user;
GRANT USAGE ON SCHEMA public TO app_superadmin_user;

-- Grant DML on public tables
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO app_tenant_user;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO app_superadmin_user;

-- Grant usage on all sequences
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO app_tenant_user;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO app_superadmin_user;

-- Non-tenant tables (platform_admins, organizations, credit_packages, processed_webhooks)
-- Tenant user can view active organizations and credit packages
GRANT SELECT ON organizations TO app_tenant_user;
GRANT SELECT ON credit_packages TO app_tenant_user;
-- Revoke platform_admins from tenant users
REVOKE ALL ON platform_admins FROM app_tenant_user;

-- Apply Row Level Security across all 13 Tenant-Owned Tables
DO $$
DECLARE
    t text;
    tenant_tables text[] := ARRAY[
        'users', 'templates', 'template_versions', 'certificates', 
        'batch_jobs', 'job_tasks', 'wallets', 'wallet_transactions', 
        'pricing_config', 'payment_orders', 'email_outbox', 'email_logs', 'audit_logs'
    ];
BEGIN
    FOREACH t IN ARRAY tenant_tables LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY;', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY;', t);
        
        -- Tenant unprivileged role policy: Requires cryptographically verified tenant ID
        EXECUTE format('
            DROP POLICY IF EXISTS %I_tenant_policy ON %I;
            CREATE POLICY %I_tenant_policy ON %I
            FOR ALL
            TO app_tenant_user
            USING (organization_id = verify_tenant_context())
            WITH CHECK (organization_id = verify_tenant_context());
        ', t, t, t, t);

        -- Superadmin role policy: Unrestricted access via dedicated app_superadmin_user pool
        EXECUTE format('
            DROP POLICY IF EXISTS %I_superadmin_policy ON %I;
            CREATE POLICY %I_superadmin_policy ON %I
            FOR ALL
            TO app_superadmin_user
            USING (true)
            WITH CHECK (true);
        ', t, t, t, t);
    END LOOP;
END $$;

