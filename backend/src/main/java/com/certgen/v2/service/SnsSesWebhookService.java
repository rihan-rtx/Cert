package com.certgen.v2.service;

import com.certgen.v2.security.SnsMessageValidator;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

@Service
public class SnsSesWebhookService {

    private static final Logger log = LoggerFactory.getLogger(SnsSesWebhookService.class);

    private final JdbcTemplate superAdminJdbcTemplate;
    private final TransactionTemplate superAdminTxTemplate;
    private final ObjectMapper objectMapper;
    private final SnsMessageValidator snsMessageValidator;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public SnsSesWebhookService(
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate superAdminJdbcTemplate,
            @Qualifier("superAdminTransactionManager") PlatformTransactionManager superAdminTransactionManager,
            ObjectMapper objectMapper,
            SnsMessageValidator snsMessageValidator) {
        this.superAdminJdbcTemplate = superAdminJdbcTemplate;
        this.superAdminTxTemplate = new TransactionTemplate(superAdminTransactionManager);
        this.objectMapper = objectMapper;
        this.snsMessageValidator = snsMessageValidator;
    }

    public record WebhookProcessResult(
            boolean success,
            String message,
            String eventType,
            String providerMessageId
    ) {
        public static WebhookProcessResult success(String message, String eventType, String providerMessageId) {
            return new WebhookProcessResult(true, message, eventType, providerMessageId);
        }

        public static WebhookProcessResult duplicate(String message) {
            return new WebhookProcessResult(true, message, "DUPLICATE", null);
        }

        public static WebhookProcessResult failure(String message) {
            return new WebhookProcessResult(false, message, "ERROR", null);
        }
    }

    public WebhookProcessResult processSnsPayload(String rawPayload, Map<String, String> headers) {
        if (rawPayload == null || rawPayload.isBlank()) {
            return WebhookProcessResult.failure("Empty payload");
        }

        try {
            JsonNode root = objectMapper.readTree(rawPayload);

            // 1. Cryptographic authentication, TopicArn, and URL security validation
            SnsMessageValidator.ValidationResult validation = snsMessageValidator.validate(root);
            if (!validation.valid()) {
                log.warn("SNS message rejected by validator: {}", validation.reason());
                return WebhookProcessResult.failure("SNS validation failed: " + validation.reason());
            }

            String type = root.has("Type") ? root.get("Type").asText() : "";
            if (type.isBlank() && headers != null) {
                type = headers.getOrDefault("x-amz-sns-message-type", "");
            }

            String messageId = root.has("MessageId") ? root.get("MessageId").asText() : UUID.randomUUID().toString();

            // 2. Handle SubscriptionConfirmation
            if ("SubscriptionConfirmation".equalsIgnoreCase(type)) {
                return handleSubscriptionConfirmation(root, messageId, rawPayload);
            }

            // 3. Handle Notification (SES event stream)
            if ("Notification".equalsIgnoreCase(type)) {
                return handleSesNotification(root, messageId, rawPayload);
            }

            log.info("Received unhandled SNS message type: {}", type);
            return WebhookProcessResult.success("Ignored message type: " + type, type, null);

        } catch (Exception ex) {
            log.error("Failed to process SNS webhook: {}", ex.getMessage(), ex);
            return WebhookProcessResult.failure("Malformed SNS payload: " + ex.getMessage());
        }
    }

    private WebhookProcessResult handleSubscriptionConfirmation(JsonNode root, String messageId, String rawPayload) {
        String subscribeUrl = root.has("SubscribeURL") ? root.get("SubscribeURL").asText() : "";
        String topicArn = root.has("TopicArn") ? root.get("TopicArn").asText() : "";

        log.info("Handling SNS SubscriptionConfirmation for topic: {}, URL: {}", topicArn, subscribeUrl);

        // Record in processed_webhooks for idempotency
        recordProcessedWebhook(messageId, "SubscriptionConfirmation", rawPayload);

        if (!subscribeUrl.isBlank() && snsMessageValidator.isValidSubscribeUrl(subscribeUrl)) {
            try {
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create(subscribeUrl))
                        .timeout(Duration.ofSeconds(10))
                        .GET()
                        .build();
                HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
                log.info("Confirmed SNS subscription via HTTP GET, response status: {}", resp.statusCode());
            } catch (Exception ex) {
                log.warn("Failed to auto-confirm SNS subscription via GET: {}", ex.getMessage());
            }
        }

        return WebhookProcessResult.success("Subscription confirmed", "SubscriptionConfirmation", null);
    }

    private WebhookProcessResult handleSesNotification(JsonNode root, String snsMessageId, String rawPayload) {
        // Enforce idempotency on SNS message ID
        boolean isNew = recordProcessedWebhook(snsMessageId, "Notification", rawPayload);
        if (!isNew) {
            log.info("Duplicate SNS notification received (id: {}), returning idempotent success", snsMessageId);
            return WebhookProcessResult.duplicate("Duplicate SNS notification ignored");
        }

        String messageContent = root.has("Message") ? root.get("Message").asText() : "";
        if (messageContent.isBlank()) {
            return WebhookProcessResult.failure("Notification Message is empty");
        }

        try {
            JsonNode sesEvent = objectMapper.readTree(messageContent);
            String rawEventType = sesEvent.has("eventType") ? sesEvent.get("eventType").asText() : "UNKNOWN";
            String eventType = normalizeSesEventType(rawEventType);

            JsonNode mailNode = sesEvent.get("mail");
            if (mailNode == null) {
                log.warn("SES event missing 'mail' node: {}", messageContent);
                return WebhookProcessResult.failure("Missing mail object");
            }

            String providerMessageId = mailNode.has("messageId") ? mailNode.get("messageId").asText() : "";
            Instant eventTimestamp = Instant.now();
            if (mailNode.has("timestamp")) {
                try {
                    eventTimestamp = Instant.parse(mailNode.get("timestamp").asText());
                } catch (Exception ignored) {}
            }

            String recipientEmail = "";
            if (mailNode.has("destination") && mailNode.get("destination").isArray() && !mailNode.get("destination").isEmpty()) {
                recipientEmail = mailNode.get("destination").get(0).asText();
            }

            // 1. Try to find matching outbox record by provider_message_id
            List<Map<String, Object>> outboxMatches = List.of();
            if (!providerMessageId.isBlank()) {
                outboxMatches = superAdminJdbcTemplate.queryForList(
                        "SELECT id, organization_id, certificate_id, recipient_email FROM email_outbox WHERE provider_message_id = ? LIMIT 1",
                        providerMessageId
                );
            }

            UUID orgId = null;
            UUID certId = null;
            UUID outboxId = null;

            if (!outboxMatches.isEmpty()) {
                Map<String, Object> outbox = outboxMatches.get(0);
                outboxId = (UUID) outbox.get("id");
                orgId = (UUID) outbox.get("organization_id");
                certId = (UUID) outbox.get("certificate_id");
                if (recipientEmail.isBlank()) {
                    recipientEmail = String.valueOf(outbox.get("recipient_email"));
                }
            }

            // 2. If provider_message_id is not yet in outbox (e.g. worker crashed right after SES returned),
            // correlate reliably using custom headers / tags embedded in the message
            if (outboxId == null) {
                UUID metadataOutboxId = extractOutboxIdFromMail(mailNode);
                UUID metadataCertId = extractCertificateIdFromMail(mailNode);

                if (metadataOutboxId != null) {
                    List<Map<String, Object>> outboxById = superAdminJdbcTemplate.queryForList(
                            "SELECT id, organization_id, certificate_id, recipient_email FROM email_outbox WHERE id = ? LIMIT 1",
                            metadataOutboxId
                    );
                    if (!outboxById.isEmpty()) {
                        Map<String, Object> ob = outboxById.get(0);
                        outboxId = (UUID) ob.get("id");
                        orgId = (UUID) ob.get("organization_id");
                        certId = (UUID) ob.get("certificate_id");
                        if (recipientEmail.isBlank()) {
                            recipientEmail = String.valueOf(ob.get("recipient_email"));
                        }
                    }
                } else if (metadataCertId != null) {
                    List<Map<String, Object>> outboxByCert = superAdminJdbcTemplate.queryForList(
                            "SELECT id, organization_id, certificate_id, recipient_email FROM email_outbox WHERE certificate_id = ? ORDER BY created_at DESC LIMIT 1",
                            metadataCertId
                    );
                    if (!outboxByCert.isEmpty()) {
                        Map<String, Object> ob = outboxByCert.get(0);
                        outboxId = (UUID) ob.get("id");
                        orgId = (UUID) ob.get("organization_id");
                        certId = (UUID) ob.get("certificate_id");
                        if (recipientEmail.isBlank()) {
                            recipientEmail = String.valueOf(ob.get("recipient_email"));
                        }
                    }
                }
            }

            // 3. Strict association: Only proceed if unambiguously correlated to a tenant and certificate
            if (certId != null && orgId != null) {
                final UUID finalOrgId = orgId;
                final UUID finalCertId = certId;
                final UUID finalOutboxId = outboxId;
                final String finalRecipientEmail = recipientEmail;
                final String finalEventType = eventType;
                final String finalProviderMessageId = providerMessageId;
                final Instant finalEventTimestamp = eventTimestamp;

                superAdminTxTemplate.executeWithoutResult(status -> {
                    // Insert into email_logs
                    String logSql = "INSERT INTO email_logs " +
                            "(id, organization_id, certificate_id, provider_message_id, recipient_email, event_type, metadata_json, event_timestamp, created_at) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?::jsonb, ?, NOW())";
                    superAdminJdbcTemplate.update(
                            logSql,
                            UUID.randomUUID(),
                            finalOrgId,
                            finalCertId,
                            finalProviderMessageId,
                            finalRecipientEmail,
                            finalEventType,
                            sesEvent.toString(),
                            Timestamp.from(finalEventTimestamp)
                    );

                    // If DELIVERED, advance outbox to SENT and ensure provider_message_id is recorded
                    if ("DELIVERED".equals(finalEventType) && finalOutboxId != null) {
                        superAdminJdbcTemplate.update(
                                "UPDATE email_outbox SET status = 'SENT', provider_message_id = COALESCE(provider_message_id, ?), " +
                                        "sent_at = COALESCE(sent_at, NOW()), error_message = NULL " +
                                        "WHERE id = ? AND status IN ('PENDING', 'DISPATCHING')",
                                finalProviderMessageId,
                                finalOutboxId
                        );
                    }

                    // If BOUNCE or COMPLAINT, log error diagnostic
                    if ("BOUNCE".equals(finalEventType) && finalOutboxId != null) {
                        String bounceInfo = sesEvent.has("bounce") ? sesEvent.get("bounce").toString() : "SES Bounce recorded";
                        superAdminJdbcTemplate.update(
                                "UPDATE email_outbox SET error_message = ? WHERE id = ?",
                                "Bounced: " + bounceInfo,
                                finalOutboxId
                        );
                    } else if ("COMPLAINT".equals(finalEventType) && finalOutboxId != null) {
                        superAdminJdbcTemplate.update(
                                "UPDATE email_outbox SET error_message = 'Spam complaint registered' WHERE id = ?",
                                finalOutboxId
                        );
                    }
                });

                log.info("Recorded SES {} event for cert {} (msgId: {})", eventType, certId, providerMessageId);
            } else {
                log.warn("Rejected uncorrelatable SES {} event (providerMessageId: {}, recipient: {})",
                        eventType, providerMessageId, recipientEmail);
            }

            return WebhookProcessResult.success("Processed " + eventType, eventType, providerMessageId);

        } catch (Exception ex) {
            log.error("Failed to parse SES notification message: {}", ex.getMessage(), ex);
            return WebhookProcessResult.failure("SES event parse error: " + ex.getMessage());
        }
    }

    private UUID extractOutboxIdFromMail(JsonNode mailNode) {
        if (mailNode == null) return null;

        // Check mail.tags.outbox_id
        if (mailNode.has("tags") && mailNode.get("tags").isObject()) {
            JsonNode tags = mailNode.get("tags");
            if (tags.has("outbox_id")) {
                JsonNode val = tags.get("outbox_id");
                String idStr = val.isArray() && !val.isEmpty() ? val.get(0).asText() : val.asText();
                try { return UUID.fromString(idStr); } catch (Exception ignored) {}
            }
        }

        // Check mail.headers array: [ {"name": "X-CertGen-Outbox-Id", "value": "..."} ]
        if (mailNode.has("headers") && mailNode.get("headers").isArray()) {
            for (JsonNode h : mailNode.get("headers")) {
                if (h.has("name") && "X-CertGen-Outbox-Id".equalsIgnoreCase(h.get("name").asText())) {
                    try { return UUID.fromString(h.get("value").asText()); } catch (Exception ignored) {}
                }
            }
        }
        return null;
    }

    private UUID extractCertificateIdFromMail(JsonNode mailNode) {
        if (mailNode == null) return null;

        // Check mail.tags.certificate_id
        if (mailNode.has("tags") && mailNode.get("tags").isObject()) {
            JsonNode tags = mailNode.get("tags");
            if (tags.has("certificate_id")) {
                JsonNode val = tags.get("certificate_id");
                String idStr = val.isArray() && !val.isEmpty() ? val.get(0).asText() : val.asText();
                try { return UUID.fromString(idStr); } catch (Exception ignored) {}
            }
        }

        // Check mail.headers array: [ {"name": "X-CertGen-Certificate-Id", "value": "..."} ]
        if (mailNode.has("headers") && mailNode.get("headers").isArray()) {
            for (JsonNode h : mailNode.get("headers")) {
                if (h.has("name") && "X-CertGen-Certificate-Id".equalsIgnoreCase(h.get("name").asText())) {
                    try { return UUID.fromString(h.get("value").asText()); } catch (Exception ignored) {}
                }
            }
        }
        return null;
    }

    private boolean recordProcessedWebhook(String webhookId, String eventType, String rawPayload) {
        String insertSql = "INSERT INTO processed_webhooks (webhook_id, source, event_type, payload, processed_at) " +
                "VALUES (?, 'SES_SNS', ?, ?::jsonb, NOW())";
        try {
            int rows = superAdminJdbcTemplate.update(insertSql, webhookId, eventType, rawPayload);
            return rows > 0;
        } catch (DuplicateKeyException ex) {
            return false;
        } catch (Exception ex) {
            String msg = ex.getMessage() != null ? ex.getMessage() : "";
            if (msg.contains("processed_webhooks_pkey") || msg.contains("23505")) {
                return false;
            }
            log.warn("Could not insert into processed_webhooks: {}", ex.getMessage());
            return true;
        }
    }

    private String normalizeSesEventType(String raw) {
        if (raw == null) return "UNKNOWN";
        return switch (raw.trim().toUpperCase()) {
            case "DELIVERY", "DELIVERED" -> "DELIVERED";
            case "BOUNCE" -> "BOUNCE";
            case "COMPLAINT" -> "COMPLAINT";
            case "OPEN" -> "OPEN";
            case "CLICK" -> "CLICK";
            default -> raw.trim().toUpperCase();
        };
    }
}
