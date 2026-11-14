package com.certgen.v2.service;

import com.certgen.v2.dto.PricingConfigDto;
import com.certgen.v2.security.TenantContextService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Service
public class PricingService {

    private final JdbcTemplate tenantJdbcTemplate;
    private final JdbcTemplate superAdminJdbcTemplate;
    private final TenantContextService tenantContextService;

    public PricingService(
            @Qualifier("jdbcTemplate") JdbcTemplate tenantJdbcTemplate,
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate superAdminJdbcTemplate,
            TenantContextService tenantContextService) {
        this.tenantJdbcTemplate = tenantJdbcTemplate;
        this.superAdminJdbcTemplate = superAdminJdbcTemplate;
        this.tenantContextService = tenantContextService;
    }

    /**
     * Resolves effective price: Organization-specific override -> Global baseline -> Fallback (1.00).
     */
    @Transactional(readOnly = true)
    public BigDecimal getEffectiveCreditCost(UUID organizationId, String credentialType) {
        if (organizationId != null) {
            tenantContextService.applyTenantContext(organizationId);
            try {
                return tenantJdbcTemplate.queryForObject(
                        "SELECT credit_cost FROM pricing_config WHERE organization_id = ? AND credential_type = ? AND is_active = TRUE",
                        BigDecimal.class,
                        organizationId,
                        credentialType
                );
            } catch (EmptyResultDataAccessException ignored) {
                // Fall back to global pricing
            }
        }

        // Global fallback
        try {
            return superAdminJdbcTemplate.queryForObject(
                    "SELECT credit_cost FROM pricing_config WHERE organization_id IS NULL AND credential_type = ? AND is_active = TRUE",
                    BigDecimal.class,
                    credentialType
            );
        } catch (EmptyResultDataAccessException ignored) {
            return new BigDecimal("1.00");
        }
    }

    /**
     * Lists applicable pricing for the tenant.
     */
    @Transactional(readOnly = true)
    public List<PricingConfigDto> getApplicablePricing(UUID organizationId) {
        if (organizationId != null) {
            tenantContextService.applyTenantContext(organizationId);
        }
        String sql = "SELECT id, organization_id, credential_type, credit_cost, is_active, updated_at " +
                "FROM pricing_config WHERE is_active = TRUE AND (organization_id = ? OR organization_id IS NULL) " +
                "ORDER BY organization_id NULLS LAST, credential_type";

        return superAdminJdbcTemplate.query(sql, (rs, rowNum) -> new PricingConfigDto(
                rs.getObject("id", UUID.class),
                rs.getObject("organization_id", UUID.class),
                rs.getString("credential_type"),
                rs.getBigDecimal("credit_cost"),
                rs.getBoolean("is_active"),
                rs.getTimestamp("updated_at").toInstant()
        ), organizationId);
    }

    /**
     * Super Admin: List all pricing records.
     */
    @Transactional(readOnly = true)
    public List<PricingConfigDto> listAllPricing() {
        String sql = "SELECT id, organization_id, credential_type, credit_cost, is_active, updated_at FROM pricing_config ORDER BY credential_type, organization_id NULLS FIRST";
        return superAdminJdbcTemplate.query(sql, (rs, rowNum) -> new PricingConfigDto(
                rs.getObject("id", UUID.class),
                rs.getObject("organization_id", UUID.class),
                rs.getString("credential_type"),
                rs.getBigDecimal("credit_cost"),
                rs.getBoolean("is_active"),
                rs.getTimestamp("updated_at").toInstant()
        ));
    }

    /**
     * Super Admin: Upsert global pricing.
     */
    @Transactional
    public void upsertGlobalPricing(String credentialType, BigDecimal creditCost, boolean isActive) {
        String sql = "INSERT INTO pricing_config (organization_id, credential_type, credit_cost, is_active, updated_at) " +
                "VALUES (NULL, ?, ?, ?, NOW()) " +
                "ON CONFLICT (credential_type) WHERE organization_id IS NULL " +
                "DO UPDATE SET credit_cost = EXCLUDED.credit_cost, is_active = EXCLUDED.is_active, updated_at = NOW()";
        superAdminJdbcTemplate.update(sql, credentialType, creditCost, isActive);
    }

    /**
     * Super Admin: Upsert organization-specific override.
     */
    @Transactional
    public void upsertOrgOverride(UUID organizationId, String credentialType, BigDecimal creditCost, boolean isActive) {
        String sql = "INSERT INTO pricing_config (organization_id, credential_type, credit_cost, is_active, updated_at) " +
                "VALUES (?, ?, ?, ?, NOW()) " +
                "ON CONFLICT (organization_id, credential_type) WHERE organization_id IS NOT NULL " +
                "DO UPDATE SET credit_cost = EXCLUDED.credit_cost, is_active = EXCLUDED.is_active, updated_at = NOW()";
        superAdminJdbcTemplate.update(sql, organizationId, credentialType, creditCost, isActive);
    }
}
