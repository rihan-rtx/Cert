package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.service.EmailOutboxService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Test Suite 5: Transactional Email Outbox Recovery & At-Least-Once Delivery")
public class EmailOutboxCrashRecoveryIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private EmailOutboxService outboxService;

    @Test
    @DisplayName("Should detect provider logs during worker crash recovery to avoid duplicate dispatch")
    void testEmailOutboxCrashRecoveryWithExistingLog() {
        UUID orgId = createTestOrganization("Email Org", "email-org-" + UUID.randomUUID());
        UUID versionId = createTestTemplateVersion(orgId);

        // Create certificate
        UUID certId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date) " +
                        "VALUES (?, ?, ?, ?, 'Jane Doe', 'jane@example.com', 'DevOps Certification', ?)",
                certId, orgId, versionId, "CERT-" + System.currentTimeMillis(), LocalDate.now()
        );

        // 1. Queue outbox task
        UUID outboxId = outboxService.queueEmail(orgId, certId, "jane@example.com", "noreply@certgen.com");
        assertNotNull(outboxId);

        // 2. Worker claims outbox task
        Long fenceToken = outboxService.claimOutboxTask(outboxId, "email-worker-1");
        assertEquals(1L, fenceToken);

        // 3. Simulate worker calling SES and obtaining SES message ID, but dying before markSent
        String sesMessageId = "ses-msg-" + UUID.randomUUID();

        // Simulate SES SNS notification arriving in email_logs
        adminJdbcTemplate.update(
                "INSERT INTO email_logs (id, organization_id, certificate_id, provider_message_id, recipient_email, event_type, metadata_json, event_timestamp) " +
                        "VALUES (?, ?, ?, ?, 'jane@example.com', 'DELIVERED', '{}'::jsonb, NOW())",
                UUID.randomUUID(), orgId, certId, sesMessageId
        );

        // 4. Reaper runs recovery on the stalled outbox task
        boolean recoveredFromLog = outboxService.recoverStaleOutboxTask(outboxId);
        assertTrue(recoveredFromLog, "Outbox task must be recovered based on provider log confirmation");

        // Verify outbox status transitioned to SENT without re-dispatching
        String status = adminJdbcTemplate.queryForObject(
                "SELECT status FROM email_outbox WHERE id = ?",
                String.class,
                outboxId
        );
        String recordedMsgId = adminJdbcTemplate.queryForObject(
                "SELECT provider_message_id FROM email_outbox WHERE id = ?",
                String.class,
                outboxId
        );

        assertEquals("SENT", status);
        assertEquals(sesMessageId, recordedMsgId);
    }

    @Test
    @DisplayName("Should reschedule outbox task for retry if worker died without any provider dispatch")
    void testEmailOutboxCrashRecoveryWithoutProviderLog() {
        UUID orgId = createTestOrganization("Email Org 2", "email-org2-" + UUID.randomUUID());
        UUID versionId = createTestTemplateVersion(orgId);

        UUID certId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date) " +
                        "VALUES (?, ?, ?, ?, 'Mark Smith', 'mark@example.com', 'Cloud Architect', ?)",
                certId, orgId, versionId, "CERT-" + System.currentTimeMillis(), LocalDate.now()
        );

        UUID outboxId = outboxService.queueEmail(orgId, certId, "mark@example.com", "noreply@certgen.com");
        outboxService.claimOutboxTask(outboxId, "email-worker-2");

        // Worker died BEFORE SES was called (no email_logs entry)
        boolean recoveredFromLog = outboxService.recoverStaleOutboxTask(outboxId);
        assertFalse(recoveredFromLog, "Task without provider log must not be marked sent");

        // Verify task was reset to PENDING for retry
        String status = adminJdbcTemplate.queryForObject(
                "SELECT status FROM email_outbox WHERE id = ?",
                String.class,
                outboxId
        );
        assertEquals("PENDING", status);
    }
}

