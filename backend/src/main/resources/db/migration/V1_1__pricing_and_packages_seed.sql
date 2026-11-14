-- ============================================================================
-- V1.1: Pricing Configuration Seed, Credit Packages & Policy Refinement
-- ============================================================================

-- 1. Seed Default Global Pricing Rules (organization_id IS NULL)
INSERT INTO pricing_config (organization_id, credential_type, credit_cost, is_active)
VALUES
    (NULL, 'STANDARD', 1.00, TRUE),
    (NULL, 'QR_VERIFIED', 1.50, TRUE),
    (NULL, 'BADGE', 2.00, TRUE)
ON CONFLICT (credential_type) WHERE organization_id IS NULL
DO UPDATE SET credit_cost = EXCLUDED.credit_cost, updated_at = NOW();

-- 2. Seed Standard Platform Credit Packages
INSERT INTO credit_packages (name, credits, price_inr, is_active)
VALUES
    ('Starter Tier (500 Credits)', 500.00, 499.00, TRUE),
    ('Professional Tier (2,500 Credits)', 2500.00, 1999.00, TRUE),
    ('Enterprise Tier (10,000 Credits)', 10000.00, 6999.00, TRUE)
ON CONFLICT DO NOTHING;

-- 3. Refine Tenant Policy on PRICING_CONFIG
-- Allow tenants to read global pricing (organization_id IS NULL) or their own org override
DROP POLICY IF EXISTS pricing_config_tenant_policy ON pricing_config;

CREATE POLICY pricing_config_tenant_select_policy ON pricing_config
    FOR SELECT
    TO app_tenant_user
    USING (organization_id IS NULL OR organization_id = verify_tenant_context());

CREATE POLICY pricing_config_tenant_mod_policy ON pricing_config
    FOR ALL
    TO app_tenant_user
    USING (organization_id = verify_tenant_context())
    WITH CHECK (organization_id = verify_tenant_context());

-- Ensure SELECT grants are explicitly present
GRANT SELECT ON pricing_config TO app_tenant_user;
GRANT SELECT ON credit_packages TO app_tenant_user;
