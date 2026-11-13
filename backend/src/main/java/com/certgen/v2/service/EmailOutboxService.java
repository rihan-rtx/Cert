package com.certgen.v2.service;

import com.certgen.v2.security.TenantContextService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class EmailOutboxService {

    private final JdbcTemplate jdbcTemplate;
    private final JdbcTemplate superAdminJdbcTemplate;
    private final TenantContextService tenantContextService;

    public EmailOutboxService(
            JdbcTemplate jdbcTemplate,
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate superAdminJdbcTemplate,
            TenantContextService tenantContextService) {
        this.jdbcTemplate = jdbcTemplate;
        this.superAdminJdbcTemplate = superAdminJdbcTemplate;
        this.tenantContextService = tenantContextService;
    }

    public record OutboxTask(
            UUID id,
            UUID organizationId,
            UUID certificateId,
            String recipientEmail,
            String senderIdentity,
            String status,
            long fenceToken
    ) {}

    @Transactional
    public UUID queueEmail(UUID organizationId, UUID certificateId, String recipientEmail, String senderIdentity) {
        tenantContextService.applyTenantContext(organizationId);

        UUID outboxId = UUID.randomUUID();
        String sql = "INSERT INTO email_outbox " +
                "(id, organization_id, certificate_id, recipient_email, sender_identity, status, attempt_count, max_attempts, next_attempt_at) " +
                "VALUES (?, ?, ?, ?, ?, 'PENDING', 0, 5, NOW())";
        jdbcTemplate.update(sql, outboxId, organizationId, certificateId, recipientEmail, senderIdentity);
        return outboxId;
    }

    @Transactional
    public Long claimOutboxTask(UUID outboxId, String workerId) {
        String claimSql = "UPDATE email_outbox SET status = 'DISPATCHING', worker_id = ?, last_heartbeat_at = NOW(), " +
                "fence_token = fence_token + 1, attempt_count = attempt_count + 1 WHERE id = ? AND status = 'PENDING' RETURNING fence_token";
        return superAdminJdbcTemplate.queryForObject(claimSql, Long.class, workerId, outboxId);
    }

    @Transactional
    public boolean markSent(UUID outboxId, String providerMessageId, long fenceToken) {
        String sql = "UPDATE email_outbox SET status = 'SENT', provider_message_id = ?, sent_at = NOW() " +
                "WHERE id = ? AND fence_token = ?";
        return superAdminJdbcTemplate.update(sql, providerMessageId, outboxId, fenceToken) > 0;
    }

    /**
     * Stale Outbox Recovery:
     * If worker process was killed after SES call but before committing status = 'SENT',
     * check email_logs for matching certificate_id. If found, transition to 'SENT' without re-dispatching.
     */
    @Transactional
    public boolean recoverStaleOutboxTask(UUID outboxId) {
        Map<String, Object> task = superAdminJdbcTemplate.queryForMap(
                "SELECT certificate_id, attempt_count, max_attempts FROM email_outbox WHERE id = ?",
                outboxId
        );
        UUID certificateId = (UUID) task.get("certificate_id");

        // Check if provider event was already recorded in email_logs
        List<Map<String, Object>> logs = superAdminJdbcTemplate.queryForList(
                "SELECT provider_message_id FROM email_logs WHERE certificate_id = ?",
                certificateId
        );

        if (!logs.isEmpty()) {
            String providerMessageId = (String) logs.get(0).get("provider_message_id");
            superAdminJdbcTemplate.update(
                    "UPDATE email_outbox SET status = 'SENT', provider_message_id = ?, sent_at = NOW() WHERE id = ?",
                    providerMessageId,
                    outboxId
            );
            return true; // Recovered without re-dispatch
        }

        // Otherwise reschedule retry
        superAdminJdbcTemplate.update(
                "UPDATE email_outbox SET status = 'PENDING', worker_id = NULL, next_attempt_at = NOW() WHERE id = ?",
                outboxId
        );
        return false;
    }
}
