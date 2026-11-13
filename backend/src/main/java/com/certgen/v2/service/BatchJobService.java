package com.certgen.v2.service;

import com.certgen.v2.dto.BatchJobResponseDto;
import com.certgen.v2.security.TenantContextService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
public class BatchJobService {

    private static final Logger log = LoggerFactory.getLogger(BatchJobService.class);

    private final JdbcTemplate jdbcTemplate;
    private final TenantContextService tenantContextService;

    public BatchJobService(JdbcTemplate jdbcTemplate, TenantContextService tenantContextService) {
        this.jdbcTemplate = jdbcTemplate;
        this.tenantContextService = tenantContextService;
    }

    @Transactional(readOnly = true)
    public List<BatchJobResponseDto> listBatches(UUID tenantId) {
        tenantContextService.applyTenantContext(tenantId);

        String sql = "SELECT id, organization_id, template_version_id, status, total_records, " +
                "processed_records, successful_records, failed_records, zip_file_url, zip_expires_at, created_at " +
                "FROM batch_jobs WHERE organization_id = ? ORDER BY created_at DESC";

        return jdbcTemplate.query(sql, (rs, rowNum) -> new BatchJobResponseDto(
                (UUID) rs.getObject("id"),
                (UUID) rs.getObject("organization_id"),
                (UUID) rs.getObject("template_version_id"),
                rs.getString("status"),
                rs.getInt("total_records"),
                rs.getInt("processed_records"),
                rs.getInt("successful_records"),
                rs.getInt("failed_records"),
                rs.getString("zip_file_url"),
                rs.getTimestamp("zip_expires_at") != null ? rs.getTimestamp("zip_expires_at").toInstant() : null,
                rs.getTimestamp("created_at").toInstant()
        ), tenantId);
    }

    @Transactional(readOnly = true)
    public BatchJobResponseDto getBatch(UUID tenantId, UUID batchId) {
        tenantContextService.applyTenantContext(tenantId);

        String sql = "SELECT id, organization_id, template_version_id, status, total_records, " +
                "processed_records, successful_records, failed_records, zip_file_url, zip_expires_at, created_at " +
                "FROM batch_jobs WHERE id = ? AND organization_id = ?";

        try {
            return jdbcTemplate.queryForObject(sql, (rs, rowNum) -> new BatchJobResponseDto(
                    (UUID) rs.getObject("id"),
                    (UUID) rs.getObject("organization_id"),
                    (UUID) rs.getObject("template_version_id"),
                    rs.getString("status"),
                    rs.getInt("total_records"),
                    rs.getInt("processed_records"),
                    rs.getInt("successful_records"),
                    rs.getInt("failed_records"),
                    rs.getString("zip_file_url"),
                    rs.getTimestamp("zip_expires_at") != null ? rs.getTimestamp("zip_expires_at").toInstant() : null,
                    rs.getTimestamp("created_at").toInstant()
            ), batchId, tenantId);
        } catch (EmptyResultDataAccessException e) {
            throw new IllegalArgumentException("Batch job not found: " + batchId);
        }
    }
}

