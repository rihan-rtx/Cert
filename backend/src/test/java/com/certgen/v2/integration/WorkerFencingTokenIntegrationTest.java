package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.service.TaskExecutionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Test Suite 3: Stale Worker Fencing Token Rejection")
public class WorkerFencingTokenIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private TaskExecutionService taskExecutionService;

    @Test
    @DisplayName("Should reject completion attempt from stale worker when fence token has been incremented")
    void testStaleWorkerFencingRejection() {
        UUID orgId = createTestOrganization("Fence Org", "fence-org-" + UUID.randomUUID());
        UUID versionId = createTestTemplateVersion(orgId);

        UUID batchId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO batch_jobs (id, organization_id, template_version_id, status) VALUES (?, ?, ?, 'PROCESSING')",
                batchId, orgId, versionId
        );

        UUID taskId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO job_tasks (id, organization_id, batch_job_id, row_index, row_data, status, fence_token) " +
                        "VALUES (?, ?, ?, 1, '{}'::jsonb, 'PENDING', 0)",
                taskId, orgId, batchId
        );

        // 1. Worker 1 claims the task
        String worker1 = "worker-node-1";
        Long worker1FenceToken = taskExecutionService.claimTask(taskId, worker1);
        assertEquals(1L, worker1FenceToken, "Initial claim must increment fence_token to 1");

        // 2. Simulate worker 1 hanging: artificially set heartbeat to 10 minutes ago
        adminJdbcTemplate.update(
                "UPDATE job_tasks SET last_heartbeat_at = NOW() - INTERVAL '10 minutes' WHERE id = ?",
                taskId
        );

        // 3. Reaper detects expired lease and re-queues task, incrementing fence_token
        Instant cutoff = Instant.now().minus(5, ChronoUnit.MINUTES);
        boolean reaped = taskExecutionService.reapStaleTask(taskId, cutoff);
        assertTrue(reaped, "Stale task must be successfully reaped");

        // Verify task is PENDING and fence_token was incremented to 2
        Long currentFence = adminJdbcTemplate.queryForObject(
                "SELECT fence_token FROM job_tasks WHERE id = ?",
                Long.class,
                taskId
        );
        assertEquals(2L, currentFence);

        // 4. Worker 2 claims the task
        String worker2 = "worker-node-2";
        Long worker2FenceToken = taskExecutionService.claimTask(taskId, worker2);
        assertEquals(3L, worker2FenceToken, "Worker 2 claim must increment fence_token to 3");

        // 5. Worker 1 wakes up and attempts to complete the task with its stale token (fence_token = 1)
        assertThrows(
                TaskExecutionService.StaleFencingTokenException.class,
                () -> taskExecutionService.completeTask(taskId, worker1FenceToken),
                "Worker 1's conditional update with stale fence_token must be rejected"
        );

        // 6. Worker 2 completes the task with its valid token (fence_token = 3)
        boolean worker2Success = taskExecutionService.completeTask(taskId, worker2FenceToken);
        assertTrue(worker2Success);

        // Verify final state in database
        String finalStatus = adminJdbcTemplate.queryForObject("SELECT status FROM job_tasks WHERE id = ?", String.class, taskId);
        Long finalFence = adminJdbcTemplate.queryForObject("SELECT fence_token FROM job_tasks WHERE id = ?", Long.class, taskId);
        String finalWorker = adminJdbcTemplate.queryForObject("SELECT worker_id FROM job_tasks WHERE id = ?", String.class, taskId);

        assertEquals("SUCCESS", finalStatus);
        assertEquals(3L, finalFence);
        assertEquals(worker2, finalWorker);
    }
}

