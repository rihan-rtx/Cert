package com.certgen.v2.service;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

/**
 * Worker execution service operating with platform background worker privileges.
 */
@Service
public class TaskExecutionService {

    private final JdbcTemplate jdbcTemplate;

    public TaskExecutionService(@Qualifier("superAdminJdbcTemplate") JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public static class StaleFencingTokenException extends RuntimeException {
        public StaleFencingTokenException(String message) {
            super(message);
        }
    }

    /**
     * Atomically claims a task and increments the fence_token.
     */
    @Transactional
    public Long claimTask(UUID taskId, String workerId) {
        String claimSql = "UPDATE job_tasks SET status = 'PROCESSING', worker_id = ?, last_heartbeat_at = NOW(), " +
                "fence_token = fence_token + 1 WHERE id = ? AND status = 'PENDING' RETURNING fence_token";
        return jdbcTemplate.queryForObject(claimSql, Long.class, workerId, taskId);
    }

    /**
     * Completes a task using fencing token conditional update.
     * Rejects stale workers if fence_token has changed.
     */
    @Transactional
    public boolean completeTask(UUID taskId, long claimedFenceToken) {
        String completeSql = "UPDATE job_tasks SET status = 'SUCCESS', completed_at = NOW() " +
                "WHERE id = ? AND fence_token = ?";
        int rowsUpdated = jdbcTemplate.update(completeSql, taskId, claimedFenceToken);
        if (rowsUpdated == 0) {
            throw new StaleFencingTokenException(
                    "Stale worker fence token rejected! Task " + taskId + " has already been claimed or re-queued with a newer fence token."
            );
        }
        return true;
    }

    /**
     * Stale task reaper: Re-queues expired tasks and bumps fence_token to invalidate stalled worker.
     */
    @Transactional
    public boolean reapStaleTask(UUID taskId, Instant expirationCutoff) {
        String reapSql = "UPDATE job_tasks SET status = 'PENDING', worker_id = NULL, fence_token = fence_token + 1 " +
                "WHERE id = ? AND status = 'PROCESSING' AND last_heartbeat_at < ?";
        int rowsUpdated = jdbcTemplate.update(reapSql, taskId, Timestamp.from(expirationCutoff));
        return rowsUpdated > 0;
    }
}
