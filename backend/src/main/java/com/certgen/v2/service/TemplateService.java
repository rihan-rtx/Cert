package com.certgen.v2.service;

import com.certgen.v2.dto.*;
import com.certgen.v2.security.TenantContextService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class TemplateService {

    private static final Logger log = LoggerFactory.getLogger(TemplateService.class);

    private final JdbcTemplate jdbcTemplate;
    private final TenantContextService tenantContextService;
    private final TemplateValidationService validationService;
    private final ObjectMapper objectMapper;
    private final OrganizationLifecycleService organizationLifecycleService;

    public TemplateService(
            JdbcTemplate jdbcTemplate,
            TenantContextService tenantContextService,
            TemplateValidationService validationService,
            ObjectMapper objectMapper,
            OrganizationLifecycleService organizationLifecycleService) {
        this.jdbcTemplate = jdbcTemplate;
        this.tenantContextService = tenantContextService;
        this.validationService = validationService;
        this.objectMapper = objectMapper;
        this.organizationLifecycleService = organizationLifecycleService;
    }

    @Transactional
    public TemplateResponseDto createTemplate(UUID organizationId, CreateTemplateRequest request) {
        if (organizationLifecycleService != null) {
            organizationLifecycleService.validateOrganizationActive(organizationId);
        }
        tenantContextService.applyTenantContext(organizationId);

        TemplateValidationService.ValidationResult valResult = validationService.validateLayout(request.getLayout());
        if (!valResult.valid()) {
            throw new IllegalArgumentException("Invalid layout: " + String.join(", ", valResult.errors()));
        }

        UUID templateId = UUID.randomUUID();
        Instant now = Instant.now();

        // 1. Insert template
        jdbcTemplate.update(
                "INSERT INTO templates (id, organization_id, name, is_archived, created_at) VALUES (?, ?, ?, FALSE, ?)",
                templateId, organizationId, request.getName(), Timestamp.from(now)
        );

        // 2. Insert initial version (version 1)
        UUID versionId = UUID.randomUUID();
        String layoutJsonStr;
        try {
            layoutJsonStr = objectMapper.writeValueAsString(request.getLayout());
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize layout JSON: " + e.getMessage(), e);
        }

        jdbcTemplate.update(
                "INSERT INTO template_versions (id, organization_id, template_id, version_number, background_file_url, " +
                        "background_type, page_width, page_height, orientation, layout_json, created_at) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)",
                versionId,
                organizationId,
                templateId,
                1,
                request.getBackgroundFileUrl(),
                request.getBackgroundType() != null ? request.getBackgroundType().toUpperCase() : "PDF",
                request.getPageWidth() > 0 ? request.getPageWidth() : 842,
                request.getPageHeight() > 0 ? request.getPageHeight() : 595,
                request.getOrientation() != null ? request.getOrientation().toUpperCase() : "LANDSCAPE",
                layoutJsonStr,
                Timestamp.from(now)
        );

        // 3. Update current_version_id
        jdbcTemplate.update(
                "UPDATE templates SET current_version_id = ? WHERE id = ? AND organization_id = ?",
                versionId, templateId, organizationId
        );

        TemplateVersionResponseDto versionDto = new TemplateVersionResponseDto(
                versionId,
                organizationId,
                templateId,
                1,
                request.getBackgroundFileUrl(),
                request.getBackgroundType() != null ? request.getBackgroundType().toUpperCase() : "PDF",
                request.getPageWidth() > 0 ? request.getPageWidth() : 842,
                request.getPageHeight() > 0 ? request.getPageHeight() : 595,
                request.getOrientation() != null ? request.getOrientation().toUpperCase() : "LANDSCAPE",
                request.getLayout(),
                now
        );

        return new TemplateResponseDto(
                templateId,
                organizationId,
                request.getName(),
                versionId,
                false,
                now,
                versionDto
        );
    }

    @Transactional
    public TemplateVersionResponseDto createTemplateVersion(UUID organizationId, UUID templateId, CreateTemplateVersionRequest request) {
        if (organizationLifecycleService != null) {
            organizationLifecycleService.validateOrganizationActive(organizationId);
        }
        tenantContextService.applyTenantContext(organizationId);

        TemplateValidationService.ValidationResult valResult = validationService.validateLayout(request.getLayout());
        if (!valResult.valid()) {
            throw new IllegalArgumentException("Invalid layout: " + String.join(", ", valResult.errors()));
        }

        // Verify template exists and is not archived
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM templates WHERE id = ? AND organization_id = ? AND is_archived = FALSE",
                Integer.class,
                templateId, organizationId
        );
        if (count == null || count == 0) {
            throw new IllegalArgumentException("Template not found or has been archived: " + templateId);
        }

        // Determine next version number
        Integer maxVersion = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(version_number), 0) FROM template_versions WHERE template_id = ? AND organization_id = ?",
                Integer.class,
                templateId, organizationId
        );
        int nextVersion = (maxVersion != null ? maxVersion : 0) + 1;

        UUID versionId = UUID.randomUUID();
        Instant now = Instant.now();
        String layoutJsonStr;
        try {
            layoutJsonStr = objectMapper.writeValueAsString(request.getLayout());
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Failed to serialize layout JSON: " + e.getMessage(), e);
        }

        // Insert immutable version
        jdbcTemplate.update(
                "INSERT INTO template_versions (id, organization_id, template_id, version_number, background_file_url, " +
                        "background_type, page_width, page_height, orientation, layout_json, created_at) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?)",
                versionId,
                organizationId,
                templateId,
                nextVersion,
                request.getBackgroundFileUrl(),
                request.getBackgroundType() != null ? request.getBackgroundType().toUpperCase() : "PDF",
                request.getPageWidth() > 0 ? request.getPageWidth() : 842,
                request.getPageHeight() > 0 ? request.getPageHeight() : 595,
                request.getOrientation() != null ? request.getOrientation().toUpperCase() : "LANDSCAPE",
                layoutJsonStr,
                Timestamp.from(now)
        );

        // Advance current_version_id
        jdbcTemplate.update(
                "UPDATE templates SET current_version_id = ? WHERE id = ? AND organization_id = ?",
                versionId, templateId, organizationId
        );

        return new TemplateVersionResponseDto(
                versionId,
                organizationId,
                templateId,
                nextVersion,
                request.getBackgroundFileUrl(),
                request.getBackgroundType() != null ? request.getBackgroundType().toUpperCase() : "PDF",
                request.getPageWidth() > 0 ? request.getPageWidth() : 842,
                request.getPageHeight() > 0 ? request.getPageHeight() : 595,
                request.getOrientation() != null ? request.getOrientation().toUpperCase() : "LANDSCAPE",
                request.getLayout(),
                now
        );
    }

    @Transactional(readOnly = true)
    public List<TemplateResponseDto> listTemplates(UUID organizationId, boolean includeArchived) {
        tenantContextService.applyTenantContext(organizationId);

        String sql = "SELECT t.id, t.organization_id, t.name, t.current_version_id, t.is_archived, t.created_at, " +
                "v.id as v_id, v.version_number, v.background_file_url, v.background_type, v.page_width, v.page_height, " +
                "v.orientation, v.layout_json, v.created_at as v_created_at " +
                "FROM templates t " +
                "LEFT JOIN template_versions v ON t.current_version_id = v.id " +
                "WHERE t.organization_id = ? " +
                (includeArchived ? "" : "AND t.is_archived = FALSE ") +
                "ORDER BY t.created_at DESC";

        return jdbcTemplate.query(sql, new TemplateRowMapper(), organizationId);
    }

    @Transactional(readOnly = true)
    public TemplateResponseDto getTemplate(UUID organizationId, UUID templateId) {
        tenantContextService.applyTenantContext(organizationId);

        String sql = "SELECT t.id, t.organization_id, t.name, t.current_version_id, t.is_archived, t.created_at, " +
                "v.id as v_id, v.version_number, v.background_file_url, v.background_type, v.page_width, v.page_height, " +
                "v.orientation, v.layout_json, v.created_at as v_created_at " +
                "FROM templates t " +
                "LEFT JOIN template_versions v ON t.current_version_id = v.id " +
                "WHERE t.id = ? AND t.organization_id = ?";

        try {
            return jdbcTemplate.queryForObject(sql, new TemplateRowMapper(), templateId, organizationId);
        } catch (EmptyResultDataAccessException e) {
            throw new IllegalArgumentException("Template not found: " + templateId);
        }
    }

    @Transactional(readOnly = true)
    public List<TemplateVersionResponseDto> listTemplateVersions(UUID organizationId, UUID templateId) {
        tenantContextService.applyTenantContext(organizationId);

        String sql = "SELECT id, organization_id, template_id, version_number, background_file_url, " +
                "background_type, page_width, page_height, orientation, layout_json, created_at " +
                "FROM template_versions " +
                "WHERE template_id = ? AND organization_id = ? " +
                "ORDER BY version_number DESC";

        return jdbcTemplate.query(sql, new TemplateVersionRowMapper(), templateId, organizationId);
    }

    @Transactional(readOnly = true)
    public TemplateVersionResponseDto getTemplateVersion(UUID organizationId, UUID templateId, int versionNumber) {
        tenantContextService.applyTenantContext(organizationId);

        String sql = "SELECT id, organization_id, template_id, version_number, background_file_url, " +
                "background_type, page_width, page_height, orientation, layout_json, created_at " +
                "FROM template_versions " +
                "WHERE template_id = ? AND version_number = ? AND organization_id = ?";

        try {
            return jdbcTemplate.queryForObject(sql, new TemplateVersionRowMapper(), templateId, versionNumber, organizationId);
        } catch (EmptyResultDataAccessException e) {
            throw new IllegalArgumentException("Template version not found: " + templateId + " v" + versionNumber);
        }
    }

    @Transactional(readOnly = true)
    public TemplateVersionResponseDto getTemplateVersionById(UUID organizationId, UUID versionId) {
        tenantContextService.applyTenantContext(organizationId);

        String sql = "SELECT id, organization_id, template_id, version_number, background_file_url, " +
                "background_type, page_width, page_height, orientation, layout_json, created_at " +
                "FROM template_versions " +
                "WHERE id = ? AND organization_id = ?";

        try {
            return jdbcTemplate.queryForObject(sql, new TemplateVersionRowMapper(), versionId, organizationId);
        } catch (EmptyResultDataAccessException e) {
            throw new IllegalArgumentException("Template version not found: " + versionId);
        }
    }

    @Transactional
    public void archiveTemplate(UUID organizationId, UUID templateId) {
        tenantContextService.applyTenantContext(organizationId);

        int updated = jdbcTemplate.update(
                "UPDATE templates SET is_archived = TRUE WHERE id = ? AND organization_id = ?",
                templateId, organizationId
        );
        if (updated == 0) {
            throw new IllegalArgumentException("Template not found: " + templateId);
        }
        log.info("Archived template {} for tenant {}", templateId, organizationId);
    }

    private class TemplateRowMapper implements RowMapper<TemplateResponseDto> {
        @Override
        public TemplateResponseDto mapRow(ResultSet rs, int rowNum) throws SQLException {
            UUID id = (UUID) rs.getObject("id");
            UUID orgId = (UUID) rs.getObject("organization_id");
            String name = rs.getString("name");
            UUID currentVerId = (UUID) rs.getObject("current_version_id");
            boolean isArchived = rs.getBoolean("is_archived");
            Instant createdAt = rs.getTimestamp("created_at").toInstant();

            TemplateVersionResponseDto currentVer = null;
            UUID vId = (UUID) rs.getObject("v_id");
            if (vId != null) {
                int vNum = rs.getInt("version_number");
                String bgUrl = rs.getString("background_file_url");
                String bgType = rs.getString("background_type");
                int width = rs.getInt("page_width");
                int height = rs.getInt("page_height");
                String orientation = rs.getString("orientation");
                String layoutJson = rs.getString("layout_json");
                Instant vCreated = rs.getTimestamp("v_created_at").toInstant();

                LayoutDefinitionDto layout = parseLayoutJson(layoutJson);
                currentVer = new TemplateVersionResponseDto(
                        vId, orgId, id, vNum, bgUrl, bgType, width, height, orientation, layout, vCreated
                );
            }

            return new TemplateResponseDto(id, orgId, name, currentVerId, isArchived, createdAt, currentVer);
        }
    }

    private class TemplateVersionRowMapper implements RowMapper<TemplateVersionResponseDto> {
        @Override
        public TemplateVersionResponseDto mapRow(ResultSet rs, int rowNum) throws SQLException {
            UUID id = (UUID) rs.getObject("id");
            UUID orgId = (UUID) rs.getObject("organization_id");
            UUID templateId = (UUID) rs.getObject("template_id");
            int vNum = rs.getInt("version_number");
            String bgUrl = rs.getString("background_file_url");
            String bgType = rs.getString("background_type");
            int width = rs.getInt("page_width");
            int height = rs.getInt("page_height");
            String orientation = rs.getString("orientation");
            String layoutJson = rs.getString("layout_json");
            Instant vCreated = rs.getTimestamp("created_at").toInstant();

            LayoutDefinitionDto layout = parseLayoutJson(layoutJson);
            return new TemplateVersionResponseDto(
                    id, orgId, templateId, vNum, bgUrl, bgType, width, height, orientation, layout, vCreated
            );
        }
    }

    private LayoutDefinitionDto parseLayoutJson(String json) {
        if (json == null || json.isBlank()) return new LayoutDefinitionDto();
        try {
            return objectMapper.readValue(json, LayoutDefinitionDto.class);
        } catch (Exception e) {
            log.error("Failed to parse layout JSON: {}", e.getMessage());
            return new LayoutDefinitionDto();
        }
    }
}
