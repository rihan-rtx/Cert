-- ============================================================================
-- V1_3: Audit Logs Append-Only Permission Hardening
-- Ensures compliance with V2_UPDATE_PLAN.md §7.1 audit trail retention requirements.
-- Explicitly revokes UPDATE and DELETE permissions on audit_logs from app_tenant_user
-- while preserving SELECT and INSERT permissions.
-- ============================================================================

REVOKE UPDATE, DELETE ON audit_logs FROM app_tenant_user;
