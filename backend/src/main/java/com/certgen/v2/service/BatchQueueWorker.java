package com.certgen.v2.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Service
public class BatchQueueWorker {

    private static final Logger log = LoggerFactory.getLogger(BatchQueueWorker.class);

    private final JdbcTemplate adminJdbcTemplate;
    private final CertificateIssuanceService certificateService;
    private final ObjectMapper objectMapper;
    private final WalletService walletService;
    private final String workerId = "worker-" + UUID.randomUUID().toString().substring(0, 8);
    private final ExecutorService virtualThreadExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public BatchQueueWorker(
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate adminJdbcTemplate,
            CertificateIssuanceService certificateService,
            ObjectMapper objectMapper,
            WalletService walletService) {
        this.adminJdbcTemplate = adminJdbcTemplate;
        this.certificateService = certificateService;
        this.objectMapper = objectMapper;
        this.walletService = walletService;
    }

    public String getWorkerId() {
        return workerId;
    }

    /**
     * Polls and processes pending tasks in the database queue using SKIP LOCKED.
     * Scheduled or invoked on-demand.
     */
    @Scheduled(fixedDelay = 2000)
    public int pollAndProcessTasks() {
        List<UUID> pendingTaskIds = claimPendingTaskBatch(25);
        if (pendingTaskIds.isEmpty()) {
            return 0;
        }

        log.debug("Worker {} claimed {} tasks for processing", workerId, pendingTaskIds.size());
        for (UUID taskId : pendingTaskIds) {
            virtualThreadExecutor.submit(() -> processSingleTask(taskId));
        }

        return pendingTaskIds.size();
    }

    /**
     * Atomically claims a batch of tasks using SKIP LOCKED and increments fence_token.
     */
    @Transactional
    public List<UUID> claimPendingTaskBatch(int limit) {
        String selectSql = "SELECT id FROM job_tasks " +
                "WHERE status = 'PENDING' " +
                "ORDER BY priority DESC, created_at ASC " +
                "LIMIT ? " +
                "FOR UPDATE SKIP LOCKED";

        List<UUID> taskIds = adminJdbcTemplate.query(selectSql, (rs, rowNum) -> (UUID) rs.getObject("id"), limit);
        if (taskIds.isEmpty()) {
            return List.of();
        }

        List<UUID> claimed = new ArrayList<>();
        for (UUID id : taskIds) {
            String claimSql = "UPDATE job_tasks " +
                    "SET status = 'PROCESSING', worker_id = ?, last_heartbeat_at = NOW(), fence_token = fence_token + 1 " +
                    "WHERE id = ? AND status = 'PENDING'";
            int updated = adminJdbcTemplate.update(claimSql, workerId, id);
            if (updated > 0) {
                claimed.add(id);
            }
        }

        return claimed;
    }

    /**
     * Executes a claimed task, generates the certificate, and commits with fence token verification.
     */
    public void processSingleTask(UUID taskId) {
        try {
            // Read task details
            String readSql = "SELECT t.id, t.organization_id, t.batch_job_id, t.row_data, t.fence_token, t.retry_count, t.max_retries, " +
                    "b.template_version_id " +
                    "FROM job_tasks t " +
                    "JOIN batch_jobs b ON t.batch_job_id = b.id " +
                    "WHERE t.id = ?";

            Map<String, Object> taskRow = adminJdbcTemplate.queryForMap(readSql, taskId);
            UUID organizationId = (UUID) taskRow.get("organization_id");
            UUID batchJobId = (UUID) taskRow.get("batch_job_id");
            UUID templateVersionId = (UUID) taskRow.get("template_version_id");
            long claimedFenceToken = ((Number) taskRow.get("fence_token")).longValue();
            Object rawRowData = taskRow.get("row_data");
            String rowDataJson = rawRowData != null ? rawRowData.toString() : "{}";

            // Mark batch as PROCESSING if still QUEUED
            adminJdbcTemplate.update(
                    "UPDATE batch_jobs SET status = 'PROCESSING' WHERE id = ? AND status = 'QUEUED'",
                    batchJobId
            );

            Map<String, Object> rowData = objectMapper.readValue(rowDataJson, new TypeReference<>() {});
            String name = Objects.toString(rowData.get("recipient_name"), "");
            String email = Objects.toString(rowData.get("recipient_email"), "");
            String course = Objects.toString(rowData.get("course_name"), "");
            String dateStr = (String) rowData.get("issue_date");
            LocalDate issueDate = (dateStr != null && !dateStr.isBlank()) ? LocalDate.parse(dateStr) : LocalDate.now();
            String policy = Objects.toString(rowData.getOrDefault("duplicate_policy", "STRICT"), "STRICT");
            String eventId = (String) rowData.get("event_id");

            Map<String, String> customFields = new HashMap<>();
            Object customObj = rowData.get("custom_fields");
            if (customObj instanceof Map<?, ?> m) {
                m.forEach((k, v) -> customFields.put(String.valueOf(k), String.valueOf(v)));
            }

            String certCode = CertificateIssuanceService.generateCertificateCode();

            // Send heartbeat before heavy processing
            renewHeartbeat(taskId, claimedFenceToken);

            // Issue certificate
            CertificateIssuanceService.IssuanceResult result = certificateService.issueBatchCertificate(
                    organizationId,
                    templateVersionId,
                    batchJobId,
                    taskId,
                    certCode,
                    name,
                    email,
                    course,
                    issueDate,
                    policy,
                    eventId,
                    customFields
            );

            // Complete task with fencing token check
            if (result.status() == CertificateIssuanceService.IssuanceStatus.ISSUED) {
                int updated = adminJdbcTemplate.update(
                        "UPDATE job_tasks SET status = 'SUCCESS', completed_at = NOW() WHERE id = ? AND fence_token = ?",
                        taskId, claimedFenceToken
                );
                if (updated == 0) {
                    throw new TaskExecutionService.StaleFencingTokenException(
                            "Worker " + workerId + " stale token rejected for task " + taskId + " (token: " + claimedFenceToken + ")"
                    );
                }
                adminJdbcTemplate.update(
                        "UPDATE batch_jobs SET processed_records = processed_records + 1, successful_records = successful_records + 1 WHERE id = ?",
                        batchJobId
                );
            } else if (result.status() == CertificateIssuanceService.IssuanceStatus.SKIPPED_DUPLICATE) {
                int updated = adminJdbcTemplate.update(
                        "UPDATE job_tasks SET status = 'SKIPPED_DUPLICATE', completed_at = NOW(), error_message = ? WHERE id = ? AND fence_token = ?",
                        result.message(), taskId, claimedFenceToken
                );
                if (updated == 0) {
                    throw new TaskExecutionService.StaleFencingTokenException("Stale worker token on duplicate skip");
                }
                adminJdbcTemplate.update(
                        "UPDATE batch_jobs SET processed_records = processed_records + 1 WHERE id = ?",
                        batchJobId
                );
            }

            checkAndFinalizeBatch(batchJobId);

        } catch (TaskExecutionService.StaleFencingTokenException e) {
            log.warn("Fencing token collision detected: {}", e.getMessage());
        } catch (Exception e) {
            log.error("Failed executing task {}: {}", taskId, e.getMessage(), e);
            handleTaskFailure(taskId, e.getMessage());
        }
    }

    private void renewHeartbeat(UUID taskId, long fenceToken) {
        adminJdbcTemplate.update(
                "UPDATE job_tasks SET last_heartbeat_at = NOW() WHERE id = ? AND fence_token = ?",
                taskId, fenceToken
        );
    }

    private void handleTaskFailure(UUID taskId, String errorMsg) {
        try {
            Map<String, Object> task = adminJdbcTemplate.queryForMap(
                    "SELECT batch_job_id, retry_count, max_retries, fence_token FROM job_tasks WHERE id = ?",
                    taskId
            );
            UUID batchJobId = (UUID) task.get("batch_job_id");
            int retries = ((Number) task.get("retry_count")).intValue() + 1;
            int maxRetries = ((Number) task.get("max_retries")).intValue();
            long token = ((Number) task.get("fence_token")).longValue();

            if (retries >= maxRetries) {
                adminJdbcTemplate.update(
                        "UPDATE job_tasks SET status = 'DEAD_LETTER', error_message = ?, completed_at = NOW() WHERE id = ? AND fence_token = ?",
                        "Dead-letter: " + errorMsg, taskId, token
                );
                adminJdbcTemplate.update(
                        "UPDATE batch_jobs SET processed_records = processed_records + 1, failed_records = failed_records + 1 WHERE id = ?",
                        batchJobId
                );
            } else {
                // Re-queue with incremented fence token
                adminJdbcTemplate.update(
                        "UPDATE job_tasks SET status = 'PENDING', worker_id = NULL, retry_count = ?, error_message = ?, fence_token = fence_token + 1 WHERE id = ? AND fence_token = ?",
                        retries, errorMsg, taskId, token
                );
            }

            checkAndFinalizeBatch(batchJobId);
        } catch (Exception ex) {
            log.error("Error in handleTaskFailure: {}", ex.getMessage());
        }
    }

    private void checkAndFinalizeBatch(UUID batchJobId) {
        String checkSql = "UPDATE batch_jobs " +
                "SET status = CASE WHEN failed_records = 0 THEN 'COMPLETED' ELSE 'PARTIAL_FAILURE' END " +
                "WHERE id = ? AND processed_records >= total_records AND status IN ('QUEUED', 'PROCESSING')";
        int updated = adminJdbcTemplate.update(checkSql, batchJobId);
        if (updated > 0) {
            log.info("Batch job {} has reached terminal completion state", batchJobId);
            settleBatchCredits(batchJobId);
        }
    }

    private void settleBatchCredits(UUID batchJobId) {
        try {
            Map<String, Object> batch = adminJdbcTemplate.queryForMap(
                    "SELECT organization_id, total_records, successful_records, credits_reserved, credits_charged " +
                    "FROM batch_jobs WHERE id = ?",
                    batchJobId
            );
            UUID organizationId = (UUID) batch.get("organization_id");
            int total = ((Number) batch.get("total_records")).intValue();
            int successful = ((Number) batch.get("successful_records")).intValue();
            java.math.BigDecimal reserved = (java.math.BigDecimal) batch.get("credits_reserved");
            java.math.BigDecimal charged = (java.math.BigDecimal) batch.get("credits_charged");

            if (reserved != null && reserved.compareTo(java.math.BigDecimal.ZERO) > 0 &&
                    (charged == null || charged.compareTo(java.math.BigDecimal.ZERO) == 0)) {
                java.math.BigDecimal unitCost = total > 0
                        ? reserved.divide(java.math.BigDecimal.valueOf(total), 2, java.math.RoundingMode.HALF_UP)
                        : java.math.BigDecimal.ONE;
                java.math.BigDecimal creditsToCharge = unitCost.multiply(java.math.BigDecimal.valueOf(successful));
                java.math.BigDecimal creditsToRefund = reserved.subtract(creditsToCharge);

                walletService.settleCredits(organizationId, creditsToCharge, creditsToRefund, batchJobId);
                adminJdbcTemplate.update("UPDATE batch_jobs SET credits_charged = ? WHERE id = ?", creditsToCharge, batchJobId);
                log.info("Settled credits for batch {}: charged={}, refunded={}", batchJobId, creditsToCharge, creditsToRefund);
            }
        } catch (Exception e) {
            log.error("Error settling credits for batch {}: {}", batchJobId, e.getMessage(), e);
        }
    }

    /**
     * Periodic reaper to detect expired worker leases, increment fence tokens, and re-queue stalled tasks.
     */
    @Scheduled(fixedDelay = 60000)
    public int reapStaleTasks() {
        String findStaleSql = "SELECT id FROM job_tasks WHERE status = 'PROCESSING' AND last_heartbeat_at < NOW() - INTERVAL '3 minutes'";
        List<UUID> staleIds = adminJdbcTemplate.query(findStaleSql, (rs, rowNum) -> (UUID) rs.getObject("id"));

        int reaped = 0;
        for (UUID id : staleIds) {
            String reapSql = "UPDATE job_tasks " +
                    "SET status = 'PENDING', worker_id = NULL, fence_token = fence_token + 1, retry_count = retry_count + 1 " +
                    "WHERE id = ? AND status = 'PROCESSING' AND last_heartbeat_at < NOW() - INTERVAL '3 minutes'";
            int count = adminJdbcTemplate.update(reapSql, id);
            if (count > 0) reaped++;
        }

        if (reaped > 0) {
            log.warn("Reaped {} stale/abandoned worker tasks", reaped);
        }
        return reaped;
    }
}

