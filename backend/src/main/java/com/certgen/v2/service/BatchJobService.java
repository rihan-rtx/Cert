package com.certgen.v2.service;

import com.certgen.v2.dto.BatchJobResponseDto;
import com.certgen.v2.dto.JobTaskResponseDto;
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

    @Transactional(readOnly = true)
    public List<JobTaskResponseDto> listBatchTasks(UUID tenantId, UUID batchId, int page, int size) {
        tenantContextService.applyTenantContext(tenantId);

        String sql = "SELECT id, batch_job_id, row_index, priority, status, error_message, " +
                "retry_count, max_retries, fence_token, completed_at, created_at " +
                "FROM job_tasks WHERE batch_job_id = ? AND organization_id = ? " +
                "ORDER BY row_index ASC LIMIT ? OFFSET ?";

        int limit = size > 0 ? size : 50;
        int offset = page >= 0 ? page * limit : 0;

        return jdbcTemplate.query(sql, (rs, rowNum) -> new JobTaskResponseDto(
                (UUID) rs.getObject("id"),
                (UUID) rs.getObject("batch_job_id"),
                rs.getInt("row_index"),
                rs.getInt("priority"),
                rs.getString("status"),
                rs.getString("error_message"),
                rs.getInt("retry_count"),
                rs.getInt("max_retries"),
                rs.getLong("fence_token"),
                rs.getTimestamp("completed_at") != null ? rs.getTimestamp("completed_at").toInstant() : null,
                rs.getTimestamp("created_at").toInstant()
        ), batchId, tenantId, limit, offset);
    }

    /**
     * Resets failed and dead-letter tasks with priority 20 (manual retry priority per spec)
     * and increments the fence token, re-arming them for queue processing.
     */
    @Transactional
    public int retryFailedTasks(UUID tenantId, UUID batchId) {
        tenantContextService.applyTenantContext(tenantId);

        // Remove any orphaned or partial certificates from previously failed tasks to avoid unique constraint collisions
        jdbcTemplate.update(
                "DELETE FROM certificates WHERE job_task_id IN (" +
                "  SELECT id FROM job_tasks WHERE batch_job_id = ? AND organization_id = ? AND status IN ('FAILED', 'DEAD_LETTER')" +
                ")", batchId, tenantId);

        String updateTasksSql = "UPDATE job_tasks " +
                "SET status = 'PENDING', priority = 20, retry_count = 0, error_message = NULL, " +
                "worker_id = NULL, fence_token = fence_token + 1 " +
                "WHERE batch_job_id = ? AND organization_id = ? AND status IN ('FAILED', 'DEAD_LETTER')";

        int rearmed = jdbcTemplate.update(updateTasksSql, batchId, tenantId);

        if (rearmed > 0) {
            String updateBatchSql = "UPDATE batch_jobs " +
                    "SET status = 'PROCESSING', " +
                    "failed_records = GREATEST(0, failed_records - ?), " +
                    "processed_records = GREATEST(0, processed_records - ?) " +
                    "WHERE id = ? AND organization_id = ?";
            jdbcTemplate.update(updateBatchSql, rearmed, rearmed, batchId, tenantId);
            log.info("Re-armed {} failed tasks for batch {} with priority 20", rearmed, batchId);
        }

        return rearmed;
    }
}

