package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.dto.SingleCertificateIssueRequest;
import com.certgen.v2.security.SnsMessageValidator;
import com.certgen.v2.service.*;
import com.certgen.v2.service.email.AwsSesEmailProvider;
import com.certgen.v2.service.email.EmailProvider;
import com.certgen.v2.service.email.EmailProviderConfig;
import com.certgen.v2.service.email.MockEmailProvider;
import com.certgen.v2.service.email.SmtpEmailProvider;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.env.MockEnvironment;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Phase 5: Transactional Outbox, SES Worker, Crash Recovery & SNS Webhooks")
public class EmailOutboxAndSesIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private CertificateIssuanceService issuanceService;

    @Autowired
    private EmailOutboxService outboxService;

    @Autowired
    private EmailOutboxWorker outboxWorker;

    @Autowired
    private StaleEmailReaperJob staleEmailReaperJob;

    @Autowired
    private SnsSesWebhookService snsSesWebhookService;

    @Autowired
    private SnsMessageValidator snsMessageValidator;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private EmailProvider emailProvider;

    private MockEmailProvider mockEmailProvider;

    @BeforeEach
    void setUp() {
        if (emailProvider instanceof MockEmailProvider mock) {
            mockEmailProvider = mock;
            mockEmailProvider.clearSentCommands();
            mockEmailProvider.setSimulateFailure(false);
        }
        if (snsMessageValidator != null) {
            snsMessageValidator.setEnforceSignature(false);
        }
    }

    @Test
    @DisplayName("1. Single certificate issuance should atomically enqueue an outbox delivery task")
    void testSingleCertificateIssuanceEnqueuesOutboxTransactionally() {
        UUID orgId = createTestOrganization("Outbox Org 1", "outbox-org1-" + UUID.randomUUID());
        UUID versionId = createTestTemplateVersion(orgId);

        SingleCertificateIssueRequest req = new SingleCertificateIssueRequest();
        req.setTemplateVersionId(versionId);
        req.setRecipientName("Alice Wonder");
        req.setRecipientEmail("alice@example.com");
        req.setCourseName("Cloud Native Engineering");
        req.setIssueDate(LocalDate.now());
        req.setDuplicatePolicy("STRICT");

        var response = issuanceService.issueSingleCertificate(orgId, req);
        assertNotNull(response);
        assertNotNull(response.id());

        // Verify outbox record created transactionally with status PENDING
        List<Map<String, Object>> outboxRows = adminJdbcTemplate.queryForList(
                "SELECT * FROM email_outbox WHERE certificate_id = ?",
                response.id()
        );
        assertEquals(1, outboxRows.size(), "Exactly one outbox record must be created");
        Map<String, Object> outbox = outboxRows.get(0);
        assertEquals("PENDING", outbox.get("status"));
        assertEquals("alice@example.com", outbox.get("recipient_email"));
        assertEquals(0, ((Number) outbox.get("attempt_count")).intValue());
        assertEquals(5, ((Number) outbox.get("max_attempts")).intValue());
        assertEquals(0L, ((Number) outbox.get("fence_token")).longValue());
    }

    @Test
    @DisplayName("2. Outbox record must roll back if certificate insertion encounters duplicate violation")
    void testOutboxRollsBackOnDuplicateCertificateFailure() {
        UUID orgId = createTestOrganization("Outbox Org 2", "outbox-org2-" + UUID.randomUUID());
        UUID versionId = createTestTemplateVersion(orgId);

        SingleCertificateIssueRequest req = new SingleCertificateIssueRequest();
        req.setTemplateVersionId(versionId);
        req.setRecipientName("Bob Builder");
        req.setRecipientEmail("bob@example.com");
        req.setCourseName("DevSecOps Foundations");
        req.setIssueDate(LocalDate.now());
        req.setDuplicatePolicy("STRICT");

        // First issuance succeeds
        var first = issuanceService.issueSingleCertificate(orgId, req);
        assertNotNull(first);

        // Second issuance violates STRICT duplicate constraint
        assertThrows(CertificateIssuanceService.DuplicateCertificateException.class, () -> {
            issuanceService.issueSingleCertificate(orgId, req);
        });

        // Exactly 1 outbox record must exist (the duplicate failure did not leave an orphaned outbox row)
        List<Map<String, Object>> outboxRows = adminJdbcTemplate.queryForList(
                "SELECT * FROM email_outbox WHERE recipient_email = 'bob@example.com'"
        );
        assertEquals(1, outboxRows.size(), "Failed duplicate must not insert an outbox task");
    }

    @Test
    @DisplayName("3. EmailOutboxWorker should claim pending task, dispatch email, and transition status to SENT")
    void testEmailOutboxWorkerClaimsAndDispatchesSuccessfully() {
        UUID orgId = createTestOrganization("Outbox Org 3", "outbox-org3-" + UUID.randomUUID());
        UUID versionId = createTestTemplateVersion(orgId);

        SingleCertificateIssueRequest req = new SingleCertificateIssueRequest();
        req.setTemplateVersionId(versionId);
        req.setRecipientName("Charlie Brown");
        req.setRecipientEmail("charlie@example.com");
        req.setCourseName("Kubernetes Administrator");
        req.setIssueDate(LocalDate.now());
        req.setDuplicatePolicy("STRICT");

        var cert = issuanceService.issueSingleCertificate(orgId, req);

        // Verify task is in queue
        UUID outboxId = adminJdbcTemplate.queryForObject(
                "SELECT id FROM email_outbox WHERE certificate_id = ?", UUID.class, cert.id()
        );
        assertNotNull(outboxId);

        // Claim and process task via outbox worker
        outboxService.claimOutboxTask(outboxId, outboxWorker.getWorkerId());
        outboxWorker.processSingleOutboxTask(outboxId);

        // Verify outbox status is SENT and provider_message_id is populated
        Map<String, Object> outbox = adminJdbcTemplate.queryForMap(
                "SELECT status, provider_message_id, fence_token, sent_at FROM email_outbox WHERE certificate_id = ?",
                cert.id()
        );
        assertEquals("SENT", outbox.get("status"));
        assertNotNull(outbox.get("provider_message_id"));
        assertNotNull(outbox.get("sent_at"));
        assertTrue(((Number) outbox.get("fence_token")).longValue() >= 1L);

        if (mockEmailProvider != null) {
            assertTrue(mockEmailProvider.getSentCommands().stream()
                    .anyMatch(cmd -> "charlie@example.com".equals(cmd.recipientEmail())),
                    "Mock provider must have received dispatch command for charlie@example.com");
        }

        // Also verify batch polling method functions cleanly
        int batchClaimed = outboxWorker.processBatch(50);
        assertTrue(batchClaimed >= 0);
    }

    @Test
    @DisplayName("4. Email worker failure triggers exponential backoff and eventual transition to FAILED")
    void testEmailOutboxWorkerBackoffAndEventualFailure() {
        UUID orgId = createTestOrganization("Outbox Org 4", "outbox-org4-" + UUID.randomUUID());
        UUID versionId = createTestTemplateVersion(orgId);

        UUID certId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date) " +
                        "VALUES (?, ?, ?, ?, 'Dave Miller', 'dave@example.com', 'Microservices Architecture', ?)",
                certId, orgId, versionId, "CERT-" + System.currentTimeMillis(), LocalDate.now()
        );

        UUID outboxId = outboxService.queueEmail(orgId, certId, "dave@example.com", "noreply@certgen.io");

        // 1. Simulate single failure: attempt_count becomes 1, status reset to PENDING with backoff
        Long fence = outboxService.claimOutboxTask(outboxId, "worker-test");
        boolean failed = outboxService.recordFailure(outboxId, "Simulated SES rate limit", fence);
        assertTrue(failed);

        Map<String, Object> row = adminJdbcTemplate.queryForMap(
                "SELECT status, attempt_count, max_attempts, next_attempt_at, error_message FROM email_outbox WHERE id = ?",
                outboxId
        );
        assertEquals("PENDING", row.get("status"));
        assertEquals(1, ((Number) row.get("attempt_count")).intValue());
        assertNotNull(row.get("error_message"));

        // 2. Simulate reaching max attempts (5)
        adminJdbcTemplate.update("UPDATE email_outbox SET attempt_count = 4, next_attempt_at = NOW() WHERE id = ?", outboxId);
        Long fence2 = adminJdbcTemplate.queryForObject(
                "UPDATE email_outbox SET status = 'DISPATCHING', fence_token = fence_token + 1 WHERE id = ? RETURNING fence_token",
                Long.class, outboxId
        );

        outboxService.recordFailure(outboxId, "Final permanent failure", fence2);

        Map<String, Object> finalRow = adminJdbcTemplate.queryForMap(
                "SELECT status, attempt_count FROM email_outbox WHERE id = ?",
                outboxId
        );
        assertEquals("FAILED", finalRow.get("status"), "Task must be marked FAILED after exhausting max attempts");
        assertEquals(5, ((Number) finalRow.get("attempt_count")).intValue());
    }

    @Test
    @DisplayName("5. Fencing token prevents stale workers from marking outbox tasks SENT")
    void testStaleWorkerFencingProtection() {
        UUID orgId = createTestOrganization("Outbox Org 5", "outbox-org5-" + UUID.randomUUID());
        UUID versionId = createTestTemplateVersion(orgId);

        UUID certId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date) " +
                        "VALUES (?, ?, ?, ?, 'Eva Green', 'eva@example.com', 'Cybersecurity', ?)",
                certId, orgId, versionId, "CERT-" + System.currentTimeMillis(), LocalDate.now()
        );

        UUID outboxId = outboxService.queueEmail(orgId, certId, "eva@example.com", "noreply@certgen.io");

        // Worker 1 claims task (fence = 1)
        Long worker1Fence = outboxService.claimOutboxTask(outboxId, "worker-1");
        assertEquals(1L, worker1Fence);

        // Lease expires, Worker 2 claims task (fence = 2)
        adminJdbcTemplate.update("UPDATE email_outbox SET status = 'PENDING' WHERE id = ?", outboxId);
        Long worker2Fence = outboxService.claimOutboxTask(outboxId, "worker-2");
        assertEquals(2L, worker2Fence);

        // Stale Worker 1 attempts to mark task SENT with old fence token 1
        boolean worker1MarkResult = outboxService.markSent(outboxId, "stale-ses-id", worker1Fence);
        assertFalse(worker1MarkResult, "Stale worker completion must be rejected due to fence token mismatch");

        // Legitimate Worker 2 marks task SENT with fence token 2
        boolean worker2MarkResult = outboxService.markSent(outboxId, "valid-ses-id", worker2Fence);
        assertTrue(worker2MarkResult, "Active worker completion with valid fence token must succeed");

        String status = adminJdbcTemplate.queryForObject("SELECT status FROM email_outbox WHERE id = ?", String.class, outboxId);
        String msgId = adminJdbcTemplate.queryForObject("SELECT provider_message_id FROM email_outbox WHERE id = ?", String.class, outboxId);
        assertEquals("SENT", status);
        assertEquals("valid-ses-id", msgId);
    }

    @Test
    @DisplayName("6. SNS Webhook Notification for DELIVERY updates email_logs and outbox status")
    void testSnsSesWebhookDeliveredEventUpdatesLogsAndOutbox() {
        UUID orgId = createTestOrganization("Outbox Org 6", "outbox-org6-" + UUID.randomUUID());
        UUID versionId = createTestTemplateVersion(orgId);

        UUID certId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date) " +
                        "VALUES (?, ?, ?, ?, 'Frank Ocean', 'frank@example.com', 'Database Design', ?)",
                certId, orgId, versionId, "CERT-" + System.currentTimeMillis(), LocalDate.now()
        );

        UUID outboxId = outboxService.queueEmail(orgId, certId, "frank@example.com", "noreply@certgen.io");
        String sesMsgId = "ses-delivery-" + UUID.randomUUID();
        adminJdbcTemplate.update("UPDATE email_outbox SET status = 'DISPATCHING', provider_message_id = ? WHERE id = ?", sesMsgId, outboxId);

        // Construct SNS SES Delivery Notification JSON
        String snsPayload = "{\n" +
                "  \"Type\": \"Notification\",\n" +
                "  \"MessageId\": \"" + UUID.randomUUID() + "\",\n" +
                "  \"TopicArn\": \"arn:aws:sns:us-east-1:123456789012:ses-events\",\n" +
                "  \"SigningCertURL\": \"https://sns.us-east-1.amazonaws.com/cert.pem\",\n" +
                "  \"Message\": \"{\\\"eventType\\\":\\\"Delivery\\\",\\\"mail\\\":{\\\"messageId\\\":\\\"" + sesMsgId + "\\\",\\\"destination\\\":[\\\"frank@example.com\\\"]},\\\"delivery\\\":{\\\"processingTimeMillis\\\":300}}\"\n" +
                "}";

        var result = snsSesWebhookService.processSnsPayload(snsPayload, Map.of());
        assertTrue(result.success());
        assertEquals("DELIVERED", result.eventType());

        // Verify email_logs has event record
        List<Map<String, Object>> logRows = adminJdbcTemplate.queryForList(
                "SELECT * FROM email_logs WHERE provider_message_id = ?",
                sesMsgId
        );
        assertEquals(1, logRows.size());
        assertEquals("DELIVERED", logRows.get(0).get("event_type"));
        assertEquals("frank@example.com", logRows.get(0).get("recipient_email"));

        // Verify outbox status was transitioned to SENT
        String outboxStatus = adminJdbcTemplate.queryForObject(
                "SELECT status FROM email_outbox WHERE id = ?",
                String.class,
                outboxId
        );
        assertEquals("SENT", outboxStatus);
    }

    @Test
    @DisplayName("7. Duplicate SNS webhook notifications are processed idempotently")
    void testSnsSesWebhookDuplicateIdempotency() {
        UUID orgId = createTestOrganization("Outbox Org 7", "outbox-org7-" + UUID.randomUUID());
        UUID versionId = createTestTemplateVersion(orgId);

        UUID certId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date) " +
                        "VALUES (?, ?, ?, ?, 'Grace Hopper', 'grace@example.com', 'Compilers', ?)",
                certId, orgId, versionId, "CERT-" + System.currentTimeMillis(), LocalDate.now()
        );

        String sesMsgId = "ses-idemp-" + UUID.randomUUID();
        UUID outboxId = outboxService.queueEmail(orgId, certId, "grace@example.com", "noreply@certgen.io");
        adminJdbcTemplate.update("UPDATE email_outbox SET provider_message_id = ? WHERE id = ?", sesMsgId, outboxId);

        String sharedSnsMessageId = "sns-uuid-" + UUID.randomUUID();
        String snsPayload = "{\n" +
                "  \"Type\": \"Notification\",\n" +
                "  \"MessageId\": \"" + sharedSnsMessageId + "\",\n" +
                "  \"TopicArn\": \"arn:aws:sns:us-east-1:123456789012:ses-events\",\n" +
                "  \"Message\": \"{\\\"eventType\\\":\\\"Delivery\\\",\\\"mail\\\":{\\\"messageId\\\":\\\"" + sesMsgId + "\\\",\\\"destination\\\":[\\\"grace@example.com\\\"]}}\"\n" +
                "}";

        // First delivery: processes successfully
        var result1 = snsSesWebhookService.processSnsPayload(snsPayload, Map.of());
        assertTrue(result1.success());
        assertEquals("DELIVERED", result1.eventType());

        // Second delivery: idempotent return (processed_webhooks barrier)
        var result2 = snsSesWebhookService.processSnsPayload(snsPayload, Map.of());
        assertTrue(result2.success());
        assertEquals("DUPLICATE", result2.eventType());

        // Assert exactly 1 entry in email_logs
        Integer logCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM email_logs WHERE provider_message_id = ?",
                Integer.class,
                sesMsgId
        );
        assertEquals(1, logCount, "Duplicate SNS webhook must not insert redundant email_logs");
    }

    @Test
    @DisplayName("8. SNS SubscriptionConfirmation webhook is recognized and auto-confirmed")
    void testSnsSubscriptionConfirmation() {
        String snsPayload = "{\n" +
                "  \"Type\": \"SubscriptionConfirmation\",\n" +
                "  \"MessageId\": \"" + UUID.randomUUID() + "\",\n" +
                "  \"TopicArn\": \"arn:aws:sns:us-east-1:123456789012:ses-events\",\n" +
                "  \"Token\": \"236245235342...\"," +
                "  \"SubscribeURL\": \"https://sns.us-east-1.amazonaws.com/?Action=ConfirmSubscription&TopicArn=test&Token=123\"\n" +
                "}";

        var result = snsSesWebhookService.processSnsPayload(snsPayload, Map.of());
        assertTrue(result.success());
        assertEquals("SubscriptionConfirmation", result.eventType());
    }

    @Test
    @DisplayName("9. Cross-tenant isolation prevents Tenant A from querying or retrying Tenant B's outbox tasks")
    void testTenantIsolationOnOutboxAndRetry() {
        UUID orgA = createTestOrganization("Org Alpha", "org-alpha-" + UUID.randomUUID());
        UUID orgB = createTestOrganization("Org Beta", "org-beta-" + UUID.randomUUID());

        UUID versionA = createTestTemplateVersion(orgA);
        UUID versionB = createTestTemplateVersion(orgB);

        UUID certA = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date) " +
                        "VALUES (?, ?, ?, ?, 'User Alpha', 'alpha@example.com', 'Course A', ?)",
                certA, orgA, versionA, "CERT-A-" + System.currentTimeMillis(), LocalDate.now()
        );

        UUID certB = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date) " +
                        "VALUES (?, ?, ?, ?, 'User Beta', 'beta@example.com', 'Course B', ?)",
                certB, orgB, versionB, "CERT-B-" + System.currentTimeMillis(), LocalDate.now()
        );

        UUID outboxA = outboxService.queueEmail(orgA, certA, "alpha@example.com", "noreply@certgen.io");
        UUID outboxB = outboxService.queueEmail(orgB, certB, "beta@example.com", "noreply@certgen.io");

        // Org A queries outbox page: only outboxA should be visible
        var pageA = outboxService.getOutboxPage(orgA, "ALL", 0, 50);
        assertEquals(1, pageA.items().size());
        assertEquals(outboxA, pageA.items().get(0).id());

        // Org B queries outbox page: only outboxB should be visible
        var pageB = outboxService.getOutboxPage(orgB, "ALL", 0, 50);
        assertEquals(1, pageB.items().size());
        assertEquals(outboxB, pageB.items().get(0).id());

        // Org A attempts to retry Org B's outbox task
        adminJdbcTemplate.update("UPDATE email_outbox SET status = 'FAILED' WHERE id = ?", outboxB);
        boolean breachAttempt = outboxService.retryOutboxTask(orgA, outboxB);
        assertFalse(breachAttempt, "Tenant A must NOT be able to retry Tenant B's outbox task");

        // Org B can retry its own task
        boolean legitimateRetry = outboxService.retryOutboxTask(orgB, outboxB);
        assertTrue(legitimateRetry, "Tenant B must be able to retry its own outbox task");
    }

    private KeyPair generateTestRsaKeyPair() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        return kpg.generateKeyPair();
    }

    private String createSignedSnsNotification(KeyPair keyPair, String certUrl, String topicArn, String messageBody) throws Exception {
        String messageId = UUID.randomUUID().toString();
        String timestamp = "2026-11-14T12:00:00.000Z";

        var rootNode = objectMapper.createObjectNode();
        rootNode.put("Type", "Notification");
        rootNode.put("MessageId", messageId);
        rootNode.put("TopicArn", topicArn);
        rootNode.put("SigningCertURL", certUrl);
        rootNode.put("Timestamp", timestamp);
        rootNode.put("Message", messageBody);
        rootNode.put("SignatureVersion", "2");

        String canonicalString = SnsMessageValidator.buildCanonicalString(rootNode, "Notification");
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(keyPair.getPrivate());
        signer.update(canonicalString.getBytes(StandardCharsets.UTF_8));
        String signature = Base64.getEncoder().encodeToString(signer.sign());

        rootNode.put("Signature", signature);
        return objectMapper.writeValueAsString(rootNode);
    }

    @Test
    @DisplayName("10. Cryptographic SNS Signature: Valid SHA256withRSA signature passes validation when enforced")
    void testValidSnsCryptographicSignatureVerifiedSuccessfully() throws Exception {
        KeyPair keyPair = generateTestRsaKeyPair();
        String certUrl = "https://sns.us-east-1.amazonaws.com/test-cert-" + UUID.randomUUID() + ".pem";
        String topicArn = "arn:aws:sns:us-east-1:123456789012:ses-events";

        X509Certificate mockCert = Mockito.mock(X509Certificate.class);
        Mockito.when(mockCert.getPublicKey()).thenReturn(keyPair.getPublic());
        snsMessageValidator.registerTestCertificate(certUrl, mockCert);
        snsMessageValidator.setEnforceSignature(true);

        String messageBody = "{\"eventType\":\"Delivery\",\"mail\":{\"messageId\":\"ses-crypto-test-1\",\"destination\":[\"valid@example.com\"]}}";
        String signedPayload = createSignedSnsNotification(keyPair, certUrl, topicArn, messageBody);

        var result = snsSesWebhookService.processSnsPayload(signedPayload, Map.of());
        assertTrue(result.success(), "Valid cryptographic signature must pass SNS validation");
        assertEquals("DELIVERED", result.eventType());
    }

    @Test
    @DisplayName("11. Cryptographic SNS Signature: Tampered message body or corrupted signature is rejected")
    void testTamperedSnsSignatureOrMessageBodyRejected() throws Exception {
        KeyPair keyPair = generateTestRsaKeyPair();
        String certUrl = "https://sns.us-east-1.amazonaws.com/test-cert-" + UUID.randomUUID() + ".pem";
        String topicArn = "arn:aws:sns:us-east-1:123456789012:ses-events";

        X509Certificate mockCert = Mockito.mock(X509Certificate.class);
        Mockito.when(mockCert.getPublicKey()).thenReturn(keyPair.getPublic());
        snsMessageValidator.registerTestCertificate(certUrl, mockCert);
        snsMessageValidator.setEnforceSignature(true);

        String messageBody = "{\"eventType\":\"Delivery\",\"mail\":{\"messageId\":\"ses-orig-1\",\"destination\":[\"tamper@example.com\"]}}";
        String signedPayload = createSignedSnsNotification(keyPair, certUrl, topicArn, messageBody);

        // 1. Tamper with the Message content after signature generation
        var tamperedNode = objectMapper.readTree(signedPayload);
        ((com.fasterxml.jackson.databind.node.ObjectNode) tamperedNode).put("Message", "{\"eventType\":\"Delivery\",\"mail\":{\"messageId\":\"ses-tampered-1\",\"destination\":[\"attacker@example.com\"]}}");
        String tamperedPayload = objectMapper.writeValueAsString(tamperedNode);

        var result1 = snsSesWebhookService.processSnsPayload(tamperedPayload, Map.of());
        assertFalse(result1.success(), "Tampered message body must fail signature validation");
        assertTrue(result1.message().contains("Cryptographic signature verification failed"));

        // 2. Corrupted signature bits
        ((com.fasterxml.jackson.databind.node.ObjectNode) tamperedNode).put("Signature", Base64.getEncoder().encodeToString("bad-signature-bytes".getBytes(StandardCharsets.UTF_8)));
        String badSigPayload = objectMapper.writeValueAsString(tamperedNode);

        var result2 = snsSesWebhookService.processSnsPayload(badSigPayload, Map.of());
        assertFalse(result2.success(), "Corrupted signature must fail signature validation");
    }

    @Test
    @DisplayName("12. Security: SigningCertURL validation strictly rejects SSRF and untrusted hostnames")
    void testUntrustedOrMaliciousSigningCertUrlRejected() {
        snsMessageValidator.setEnforceSignature(true);

        List<String> maliciousCertUrls = List.of(
                "http://sns.us-east-1.amazonaws.com/cert.pem",
                "https://localhost/cert.pem",
                "https://127.0.0.1/cert.pem",
                "https://10.0.0.1/cert.pem",
                "https://192.168.1.1/cert.pem",
                "https://169.254.169.254/latest/meta-data/",
                "https://s3.amazonaws.com/cert.pem",
                "https://sns.us-east-1.attacker.com/cert.pem",
                "https://sns.us-east-1.amazonaws.com/cert.txt"
        );

        for (String maliciousUrl : maliciousCertUrls) {
            assertFalse(snsMessageValidator.isValidSigningCertUrl(maliciousUrl),
                    "Must reject malicious or invalid SigningCertURL: " + maliciousUrl);

            var root = objectMapper.createObjectNode();
            root.put("Type", "Notification");
            root.put("MessageId", UUID.randomUUID().toString());
            root.put("TopicArn", "arn:aws:sns:us-east-1:123456789012:ses-events");
            root.put("SigningCertURL", maliciousUrl);
            root.put("SignatureVersion", "2");
            root.put("Signature", "dGVzdA==");
            root.put("Message", "{}");

            var validation = snsMessageValidator.validate(root);
            assertFalse(validation.valid(), "Validator must reject invalid SigningCertURL: " + maliciousUrl);
            assertTrue(validation.reason().contains("Invalid or untrusted SigningCertURL"));
        }

        assertTrue(snsMessageValidator.isValidSigningCertUrl("https://sns.us-east-1.amazonaws.com/SimpleNotificationService-test.pem"));
        assertTrue(snsMessageValidator.isValidSigningCertUrl("https://sns.eu-west-1.amazonaws.com/SimpleNotificationService-prod.pem"));
    }

    @Test
    @DisplayName("13. Security: SubscribeURL strictly rejects SSRF, HTTP, and non-SNS endpoints")
    void testUntrustedOrMaliciousSubscribeUrlRejected() {
        List<String> maliciousSubscribeUrls = List.of(
                "http://sns.us-east-1.amazonaws.com/?Action=Confirm",
                "https://localhost:8080/confirm",
                "https://127.0.0.1/confirm",
                "https://169.254.169.254/latest/meta-data/",
                "https://attacker.com/confirm",
                "https://sns.us-east-1.amazonaws.com.evil.com/test"
        );

        for (String badUrl : maliciousSubscribeUrls) {
            assertFalse(snsMessageValidator.isValidSubscribeUrl(badUrl),
                    "Must reject invalid SubscribeURL: " + badUrl);

            var root = objectMapper.createObjectNode();
            root.put("Type", "SubscriptionConfirmation");
            root.put("MessageId", UUID.randomUUID().toString());
            root.put("TopicArn", "arn:aws:sns:us-east-1:123456789012:ses-events");
            root.put("Token", "test-token");
            root.put("SubscribeURL", badUrl);

            var validation = snsMessageValidator.validate(root);
            assertFalse(validation.valid(), "Validator must reject untrusted SubscribeURL: " + badUrl);
            assertTrue(validation.reason().contains("Invalid or untrusted SubscribeURL"));
        }

        assertTrue(snsMessageValidator.isValidSubscribeUrl("https://sns.us-east-1.amazonaws.com/?Action=ConfirmSubscription&TopicArn=test&Token=123"));
    }

    @Test
    @DisplayName("14. Security: Webhook rejects notifications originating from unauthorized TopicArn")
    void testUnauthorizedTopicArnRejected() {
        String payload = "{\n" +
                "  \"Type\": \"Notification\",\n" +
                "  \"MessageId\": \"" + UUID.randomUUID() + "\",\n" +
                "  \"TopicArn\": \"arn:aws:sns:us-east-1:999999999999:attacker-unauthorized-topic\",\n" +
                "  \"Message\": \"{\\\"eventType\\\":\\\"Delivery\\\"}\"\n" +
                "}";

        var result = snsSesWebhookService.processSnsPayload(payload, Map.of());
        assertFalse(result.success(), "Payload from unauthorized TopicArn must be rejected");
        assertTrue(result.message().contains("Unauthorized TopicArn"));
    }

    @Test
    @DisplayName("15. SES Crash Recovery: Unsaved provider_message_id is recovered using embedded outbox metadata")
    void testSesCrashRecoveryWhenProviderMessageIdIsNullUsingMetadataCorrelation() {
        UUID orgId = createTestOrganization("Crash Org", "crash-org-" + UUID.randomUUID());
        UUID versionId = createTestTemplateVersion(orgId);

        UUID certId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date) " +
                        "VALUES (?, ?, ?, ?, 'Crash Recovery User', 'crash@example.com', 'Resilient Cloud Systems', ?)",
                certId, orgId, versionId, "CERT-" + System.currentTimeMillis(), LocalDate.now()
        );

        UUID outboxId = outboxService.queueEmail(orgId, certId, "crash@example.com", "noreply@certgen.io");

        // Simulate worker claiming the task, calling SES, but CRASHING before updating provider_message_id
        adminJdbcTemplate.update("UPDATE email_outbox SET status = 'DISPATCHING', provider_message_id = NULL WHERE id = ?", outboxId);

        String sesMsgId = "ses-recovered-" + UUID.randomUUID();

        // SNS webhook delivers notification with mail.headers containing X-CertGen-Outbox-Id and X-CertGen-Certificate-Id
        String snsPayload = "{\n" +
                "  \"Type\": \"Notification\",\n" +
                "  \"MessageId\": \"" + UUID.randomUUID() + "\",\n" +
                "  \"TopicArn\": \"arn:aws:sns:us-east-1:123456789012:ses-events\",\n" +
                "  \"Message\": \"{\\\"eventType\\\":\\\"Delivery\\\",\\\"mail\\\":{\\\"messageId\\\":\\\"" + sesMsgId + "\\\",\\\"destination\\\":[\\\"crash@example.com\\\"],\\\"headers\\\":[{\\\"name\\\":\\\"X-CertGen-Outbox-Id\\\",\\\"value\\\":\\\"" + outboxId + "\\\"},{\\\"name\\\":\\\"X-CertGen-Certificate-Id\\\",\\\"value\\\":\\\"" + certId + "\\\"}]}}\"\n" +
                "}";

        var result = snsSesWebhookService.processSnsPayload(snsPayload, Map.of());
        assertTrue(result.success());
        assertEquals("DELIVERED", result.eventType());

        // Verify outbox was successfully updated to SENT with the recovered provider_message_id
        Map<String, Object> outbox = adminJdbcTemplate.queryForMap(
                "SELECT status, provider_message_id FROM email_outbox WHERE id = ?",
                outboxId
        );
        assertEquals("SENT", outbox.get("status"));
        assertEquals(sesMsgId, outbox.get("provider_message_id"));

        // Verify email_logs has event with correct certId
        List<Map<String, Object>> logs = adminJdbcTemplate.queryForList(
                "SELECT certificate_id, event_type FROM email_logs WHERE provider_message_id = ?",
                sesMsgId
        );
        assertEquals(1, logs.size());
        assertEquals(certId, logs.get(0).get("certificate_id"));

        // Verify stale reaper job sees it as completed and causes no side effects
        assertDoesNotThrow(() -> staleEmailReaperJob.runStaleTaskReconciliation());
        String postReaperStatus = adminJdbcTemplate.queryForObject("SELECT status FROM email_outbox WHERE id = ?", String.class, outboxId);
        assertEquals("SENT", postReaperStatus);
    }

    @Test
    @DisplayName("16. Worker Concurrency: Workers only claim PENDING tasks and never steal active DISPATCHING tasks")
    void testWorkerConcurrencyOnlyClaimsPendingTasksNotActiveDispatching() {
        // Clear leftover outbox records from preceding test suites for isolated queue verification
        adminJdbcTemplate.update("DELETE FROM email_logs");
        adminJdbcTemplate.update("DELETE FROM email_outbox");

        UUID orgId = createTestOrganization("Concurrency Org", "concur-org-" + UUID.randomUUID());
        UUID versionId = createTestTemplateVersion(orgId);

        UUID cert1 = UUID.randomUUID();
        UUID cert2 = UUID.randomUUID();
        adminJdbcTemplate.update("INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date) VALUES (?, ?, ?, 'C1', 'User 1', 'u1@test.com', 'Course 1', NOW())", cert1, orgId, versionId);
        adminJdbcTemplate.update("INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date) VALUES (?, ?, ?, 'C2', 'User 2', 'u2@test.com', 'Course 2', NOW())", cert2, orgId, versionId);

        UUID outbox1 = outboxService.queueEmail(orgId, cert1, "u1@test.com", "noreply@certgen.io");
        UUID outbox2 = outboxService.queueEmail(orgId, cert2, "u2@test.com", "noreply@certgen.io");

        // Worker 1 claims pending batch
        var claimedByWorker1 = outboxService.claimPendingOutboxBatch(10, "worker-alpha");
        assertTrue(claimedByWorker1.contains(outbox1));
        assertTrue(claimedByWorker1.contains(outbox2));

        // Both tasks are now in DISPATCHING status
        String status1 = adminJdbcTemplate.queryForObject("SELECT status FROM email_outbox WHERE id = ?", String.class, outbox1);
        String status2 = adminJdbcTemplate.queryForObject("SELECT status FROM email_outbox WHERE id = ?", String.class, outbox2);
        assertEquals("DISPATCHING", status1);
        assertEquals("DISPATCHING", status2);

        // Worker 2 attempts to claim pending batch while worker 1 is active
        var claimedByWorker2 = outboxService.claimPendingOutboxBatch(10, "worker-beta");
        assertFalse(claimedByWorker2.contains(outbox1),
                "Worker 2 must not claim outbox1 while it is DISPATCHING");
        assertFalse(claimedByWorker2.contains(outbox2),
                "Worker 2 must not claim outbox2 while it is DISPATCHING");

        // Direct claimOutboxTask must also fail because status is DISPATCHING, not PENDING
        assertThrows(org.springframework.dao.EmptyResultDataAccessException.class, () ->
                outboxService.claimOutboxTask(outbox1, "worker-gamma"),
                "claimOutboxTask must fail on non-PENDING tasks"
        );

        // Clean up
        outboxService.markSent(outbox1, "msg-1", 1L);
        outboxService.markSent(outbox2, "msg-2", 1L);
    }

    @Test
    @DisplayName("17. Manual Retry Lifecycle: Only FAILED tasks can be retried; PENDING, DISPATCHING, SENT, and CANCELLED are rejected")
    void testManualRetryRestrictedStrictlyToFailedTasks() {
        UUID orgId = createTestOrganization("Retry Org", "retry-org-" + UUID.randomUUID());
        UUID versionId = createTestTemplateVersion(orgId);

        UUID certId = UUID.randomUUID();
        adminJdbcTemplate.update("INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date) VALUES (?, ?, ?, 'CR-1', 'Retry User', 'retry@test.com', 'Course R', NOW())", certId, orgId, versionId);

        UUID outboxId = outboxService.queueEmail(orgId, certId, "retry@test.com", "noreply@certgen.io");

        // 1. PENDING: cannot retry
        assertFalse(outboxService.retryOutboxTask(orgId, outboxId), "Must not allow retrying PENDING task");

        // 2. DISPATCHING: cannot retry
        adminJdbcTemplate.update("UPDATE email_outbox SET status = 'DISPATCHING' WHERE id = ?", outboxId);
        assertFalse(outboxService.retryOutboxTask(orgId, outboxId), "Must not allow retrying DISPATCHING task");

        // 3. SENT: cannot retry
        adminJdbcTemplate.update("UPDATE email_outbox SET status = 'SENT' WHERE id = ?", outboxId);
        assertFalse(outboxService.retryOutboxTask(orgId, outboxId), "Must not allow retrying SENT task");

        // 4. CANCELLED: cannot retry
        adminJdbcTemplate.update("UPDATE email_outbox SET status = 'CANCELLED' WHERE id = ?", outboxId);
        assertFalse(outboxService.retryOutboxTask(orgId, outboxId), "Must not allow retrying CANCELLED task");

        // 5. FAILED: retry allowed
        adminJdbcTemplate.update("UPDATE email_outbox SET status = 'FAILED', attempt_count = 5, error_message = 'Network error' WHERE id = ?", outboxId);
        boolean retrySuccess = outboxService.retryOutboxTask(orgId, outboxId);
        assertTrue(retrySuccess, "Must allow retrying FAILED task");

        Map<String, Object> updatedRow = adminJdbcTemplate.queryForMap("SELECT status, attempt_count, error_message FROM email_outbox WHERE id = ?", outboxId);
        assertEquals("PENDING", updatedRow.get("status"));
        assertEquals(0, ((Number) updatedRow.get("attempt_count")).intValue());
        assertNull(updatedRow.get("error_message"));
    }

    @Test
    @DisplayName("18. Configuration Guard: EmailProviderConfig fails fast in production on missing, invalid, or mock providers")
    void testProductionEmailProviderConfigurationFailFast() {
        EmailProviderConfig config = new EmailProviderConfig();

        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("production");

        MockEnvironment shortProdEnv = new MockEnvironment();
        shortProdEnv.setActiveProfiles("prod");

        // 1. production + provider=mock + allow-mock=true -> failure
        IllegalStateException ex1 = assertThrows(IllegalStateException.class, () ->
                config.emailProvider("mock", true, "us-east-1", "", "", "", null, prodEnv)
        );
        assertTrue(ex1.getMessage().contains("categorically prohibited in production"));

        // 2. prod + provider=mock + allow-mock=true -> failure
        IllegalStateException ex2 = assertThrows(IllegalStateException.class, () ->
                config.emailProvider("mock", true, "us-east-1", "", "", "", null, shortProdEnv)
        );
        assertTrue(ex2.getMessage().contains("categorically prohibited in production"));

        // 3. production + provider=mock + allow-mock=false -> failure
        IllegalStateException ex3 = assertThrows(IllegalStateException.class, () ->
                config.emailProvider("mock", false, "us-east-1", "", "", "", null, prodEnv)
        );
        assertTrue(ex3.getMessage().contains("categorically prohibited in production"));

        // 4. dev + provider=mock with permitted configuration -> success
        MockEnvironment devEnv = new MockEnvironment();
        devEnv.setActiveProfiles("dev");
        EmailProvider devProvider = config.emailProvider("mock", false, "us-east-1", "", "", "", null, devEnv);
        assertNotNull(devProvider);
        assertTrue(devProvider instanceof MockEmailProvider);

        // 5. test + provider=mock -> success
        MockEnvironment testEnv = new MockEnvironment();
        testEnv.setActiveProfiles("test");
        EmailProvider testProvider = config.emailProvider("mock", false, "us-east-1", "", "", "", null, testEnv);
        assertNotNull(testProvider);
        assertTrue(testProvider instanceof MockEmailProvider);

        // 6. production + provider=ses -> existing behavior preserved
        EmailProvider sesProvider = config.emailProvider("ses", false, "us-east-1", "access", "secret", "http://localhost:4566", null, prodEnv);
        assertNotNull(sesProvider);
        assertTrue(sesProvider instanceof AwsSesEmailProvider);

        // 7. production + provider=smtp -> existing behavior preserved
        JavaMailSender mockMailSender = Mockito.mock(JavaMailSender.class);
        EmailProvider smtpProvider = config.emailProvider("smtp", false, "us-east-1", "", "", "", mockMailSender, prodEnv);
        assertNotNull(smtpProvider);
        assertTrue(smtpProvider instanceof SmtpEmailProvider);

        // 8. Empty/missing provider fails fast in production
        IllegalStateException ex8 = assertThrows(IllegalStateException.class, () ->
                config.emailProvider("", false, "us-east-1", "", "", "", null, prodEnv)
        );
        assertTrue(ex8.getMessage().contains("must be configured in production"));

        // 9. Unrecognized provider fails fast in production
        IllegalStateException ex9 = assertThrows(IllegalStateException.class, () ->
                config.emailProvider("unknown-gateway", false, "us-east-1", "", "", "", null, prodEnv)
        );
        assertTrue(ex9.getMessage().contains("must be configured in production"));

        // 10. SES provider without region fails fast
        IllegalStateException ex10 = assertThrows(IllegalStateException.class, () ->
                config.emailProvider("ses", false, "", "", "", "", null, prodEnv)
        );
        assertTrue(ex10.getMessage().contains("AWS SES region"));

        // 11. SMTP provider without mailSender fails fast
        IllegalStateException ex11 = assertThrows(IllegalStateException.class, () ->
                config.emailProvider("smtp", false, "us-east-1", "", "", "", null, prodEnv)
        );
        assertTrue(ex11.getMessage().contains("JavaMailSender is required"));
    }
}
