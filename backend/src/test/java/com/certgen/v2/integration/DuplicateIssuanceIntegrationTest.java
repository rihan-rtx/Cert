package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.security.TenantContextHolder;
import com.certgen.v2.service.CertificateIssuanceService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Test Suite 2: Concurrency-Safe Duplicate Issuance")
public class DuplicateIssuanceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private CertificateIssuanceService issuanceService;

    @Test
    @DisplayName("Should enforce partial unique constraint and catch duplicate concurrent issuance")
    void testConcurrentDuplicateIssuance() throws Exception {
        UUID orgId = createTestOrganization("Issuance Org", "issuance-org-" + UUID.randomUUID());
        UUID versionId = createTestTemplateVersion(orgId);

        // Create batch job
        UUID batchId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO batch_jobs (id, organization_id, template_version_id, status) VALUES (?, ?, ?, 'PROCESSING')",
                batchId, orgId, versionId
        );

        // Create 2 tasks representing identical certificate issuance requests
        UUID task1Id = UUID.randomUUID();
        UUID task2Id = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO job_tasks (id, organization_id, batch_job_id, row_index, row_data, status) VALUES (?, ?, ?, 1, '{}'::jsonb, 'PROCESSING')",
                task1Id, orgId, batchId
        );
        adminJdbcTemplate.update(
                "INSERT INTO job_tasks (id, organization_id, batch_job_id, row_index, row_data, status) VALUES (?, ?, ?, 2, '{}'::jsonb, 'PROCESSING')",
                task2Id, orgId, batchId
        );

        String recipientEmail = "john.doe@example.com";
        String courseName = "Advanced Spring & Microservices";

        int threadCount = 2;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch endGate = new CountDownLatch(threadCount);

        AtomicInteger issuedCount = new AtomicInteger(0);
        AtomicInteger skippedCount = new AtomicInteger(0);

        executor.submit(() -> {
            try {
                TenantContextHolder.setTenantId(orgId);
                startGate.await();
                CertificateIssuanceService.IssuanceResult res = issuanceService.issueCertificate(
                        orgId, versionId, batchId, task1Id,
                        "CERT-" + System.currentTimeMillis() + "-1",
                        "John Doe", recipientEmail, courseName,
                        LocalDate.now(), true
                );
                if (res.status() == CertificateIssuanceService.IssuanceStatus.ISSUED) {
                    issuedCount.incrementAndGet();
                } else if (res.status() == CertificateIssuanceService.IssuanceStatus.SKIPPED_DUPLICATE) {
                    skippedCount.incrementAndGet();
                }
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                TenantContextHolder.clear();
                endGate.countDown();
            }
        });

        executor.submit(() -> {
            try {
                TenantContextHolder.setTenantId(orgId);
                startGate.await();
                CertificateIssuanceService.IssuanceResult res = issuanceService.issueCertificate(
                        orgId, versionId, batchId, task2Id,
                        "CERT-" + System.currentTimeMillis() + "-2",
                        "John Doe", recipientEmail, courseName,
                        LocalDate.now(), true
                );
                if (res.status() == CertificateIssuanceService.IssuanceStatus.ISSUED) {
                    issuedCount.incrementAndGet();
                } else if (res.status() == CertificateIssuanceService.IssuanceStatus.SKIPPED_DUPLICATE) {
                    skippedCount.incrementAndGet();
                }
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                TenantContextHolder.clear();
                endGate.countDown();
            }
        });

        startGate.countDown();
        assertTrue(endGate.await(10, TimeUnit.SECONDS), "Concurrent issuance did not complete in time");
        executor.shutdown();

        assertEquals(1, issuedCount.get(), "Exactly one certificate should be issued");
        assertEquals(1, skippedCount.get(), "The concurrent duplicate must be caught and marked SKIPPED_DUPLICATE");

        // Verify database: Exactly 1 certificate in certificates table for this recipient and course
        Integer certCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM certificates WHERE organization_id = ? AND recipient_email = ? AND course_name = ?",
                Integer.class,
                orgId, recipientEmail, courseName
        );
        assertEquals(1, certCount);

        // Verify task status in database
        String task1Status = adminJdbcTemplate.queryForObject("SELECT status FROM job_tasks WHERE id = ?", String.class, task1Id);
        String task2Status = adminJdbcTemplate.queryForObject("SELECT status FROM job_tasks WHERE id = ?", String.class, task2Id);

        assertTrue(
                ("SUCCESS".equals(task1Status) && "SKIPPED_DUPLICATE".equals(task2Status)) ||
                ("SUCCESS".equals(task2Status) && "SKIPPED_DUPLICATE".equals(task1Status)),
                "One task must be SUCCESS and one SKIPPED_DUPLICATE"
        );
    }
}
