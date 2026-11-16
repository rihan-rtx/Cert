package com.certgen.v2.service;

import com.certgen.v2.dto.OrganizationResponseDto;
import com.certgen.v2.dto.OrganizationUpdateRequestDto;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class OrganizationTenantService {

    private static final Logger log = LoggerFactory.getLogger(OrganizationTenantService.class);

    private final JdbcTemplate superAdminJdbcTemplate;
    private final ObjectMapper objectMapper;
    private final AuditLogService auditLogService;

    public OrganizationTenantService(
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate superAdminJdbcTemplate,
            ObjectMapper objectMapper,
            AuditLogService auditLogService) {
        this.superAdminJdbcTemplate = superAdminJdbcTemplate;
        this.objectMapper = objectMapper;
        this.auditLogService = auditLogService;
    }

    public OrganizationResponseDto getOrganization(UUID organizationId) {
        String orgSql = "SELECT id, name, slug, status, settings_json, created_at FROM organizations WHERE id = ?";
        List<Map<String, Object>> rows = superAdminJdbcTemplate.queryForList(orgSql, organizationId);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Organization not found with ID: " + organizationId);
        }

        Map<String, Object> orgRow = rows.get(0);
        String name = (String) orgRow.get("name");
        String slug = (String) orgRow.get("slug");
        String status = (String) orgRow.get("status");
        Timestamp createdAtTs = (Timestamp) orgRow.get("created_at");
        Instant createdAt = createdAtTs != null ? createdAtTs.toInstant() : Instant.now();

        Map<String, Object> settings = Map.of();
        String settingsStr = String.valueOf(orgRow.get("settings_json"));
        if (settingsStr != null && !settingsStr.isBlank()) {
            try {
                settings = objectMapper.readValue(settingsStr, Map.class);
            } catch (Exception ignored) {}
        }

        BigDecimal availableBalance = BigDecimal.ZERO;
        BigDecimal reservedBalance = BigDecimal.ZERO;
        String walletSql = "SELECT available_balance, reserved_balance FROM wallets WHERE organization_id = ?";
        List<Map<String, Object>> walletRows = superAdminJdbcTemplate.queryForList(walletSql, organizationId);
        if (!walletRows.isEmpty()) {
            availableBalance = (BigDecimal) walletRows.get(0).get("available_balance");
            reservedBalance = (BigDecimal) walletRows.get(0).get("reserved_balance");
        }

        long userCount = queryCount("SELECT COUNT(*) FROM users WHERE organization_id = ?", organizationId);
        long certCount = queryCount("SELECT COUNT(*) FROM certificates WHERE organization_id = ?", organizationId);
        long templateCount = queryCount("SELECT COUNT(*) FROM templates WHERE organization_id = ?", organizationId);
        long batchCount = queryCount("SELECT COUNT(*) FROM batch_jobs WHERE organization_id = ?", organizationId);

        return new OrganizationResponseDto(
                organizationId,
                name,
                slug,
                status,
                settings,
                createdAt,
                availableBalance,
                reservedBalance,
                userCount,
                certCount,
                templateCount,
                batchCount
        );
    }

    @Transactional
    public OrganizationResponseDto updateOrganization(
            UUID organizationId,
            OrganizationUpdateRequestDto req,
            UUID userId,
            String ipAddress) throws Exception {

        OrganizationResponseDto existing = getOrganization(organizationId);

        if ("SUSPENDED".equalsIgnoreCase(existing.status()) || "ARCHIVED".equalsIgnoreCase(existing.status())) {
            throw new IllegalStateException("Cannot update settings for a " + existing.status().toLowerCase() + " organization");
        }

        String newName = (req.name() != null && !req.name().isBlank()) ? req.name().trim() : existing.name();
        Map<String, Object> newSettings = new HashMap<>(existing.settings());
        if (req.settings() != null) {
            newSettings.putAll(req.settings());
        }
        String settingsJson = objectMapper.writeValueAsString(newSettings);

        superAdminJdbcTemplate.update(
                "UPDATE organizations SET name = ?, settings_json = ?::jsonb WHERE id = ?",
                newName, settingsJson, organizationId
        );

        auditLogService.recordEvent(
                organizationId,
                userId,
                "TENANT_USER",
                "ORGANIZATION_SETTINGS_UPDATED",
                "ORGANIZATION",
                organizationId.toString(),
                Map.of("previous_name", existing.name(), "new_name", newName, "settings", newSettings),
                ipAddress
        );

        log.info("Tenant user {} updated organization {} settings", userId, organizationId);
        return getOrganization(organizationId);
    }

    private long queryCount(String sql, Object... params) {
        Long count = superAdminJdbcTemplate.queryForObject(sql, Long.class, params);
        return count != null ? count : 0L;
    }
}
