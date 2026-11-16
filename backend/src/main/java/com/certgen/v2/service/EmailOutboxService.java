package com.certgen.v2.service;

import com.certgen.v2.dto.EmailOutboxItemDto;
import com.certgen.v2.dto.EmailOutboxPageResponseDto;
import com.certgen.v2.security.TenantContextService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Service
public class EmailOutboxService {

    private static final Logger log = LoggerFactory.getLogger(EmailOutboxService.class);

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

    public record OutboxTaskDetails(
            UUID id,
            UUID organizationId,
            UUID certificateId,
            String recipientEmail,
            String senderIdentity,
            String status,
            long fenceToken,
            int attemptCount,
            int maxAttempts
    ) {}

    @Transactional
    public UUID queueEmail(UUID organizationId, UUID certificateId, String recipientEmail, String senderIdentity) {
        tenantContextService.applyTenantContext(organizationId);

        if (recipientEmail != null && (recipientEmail.endsWith(".invalid") || recipientEmail.endsWith("@unspecified.legacy.invalid"))) {
            throw new IllegalArgumentException("Cannot queue email for placeholder/missing legacy recipient address: " + recipientEmail);
        }

        UUID outboxId = UUID.randomUUID();
        String effectiveSender = (senderIdentity != null && !senderIdentity.isBlank())
                ? senderIdentity.trim()
                : "noreply@certgen.io";

        String sql = "INSERT INTO email_outbox " +
                "(id, organization_id, certificate_id, recipient_email, sender_identity, status, attempt_count, max_attempts, next_attempt_at, created_at) " +
                "VALUES (?, ?, ?, ?, ?, 'PENDING', 0, 5, NOW(), NOW())";
        jdbcTemplate.update(sql, outboxId, organizationId, certificateId, recipientEmail.trim().toLowerCase(), effectiveSender);
        return outboxId;
    }

    @Transactional
    public Long claimOutboxTask(UUID outboxId, String workerId) {
        String claimSql = "UPDATE email_outbox SET status = 'DISPATCHING', worker_id = ?, last_heartbeat_at = NOW(), " +
                "fence_token = fence_token + 1 WHERE id = ? AND status = 'PENDING' RETURNING fence_token";
        return superAdminJdbcTemplate.queryForObject(claimSql, Long.class, workerId, outboxId);
    }

    @Transactional
    public List<UUID> claimPendingOutboxBatch(int limit, String workerId) {
        String selectSql = "SELECT id FROM email_outbox " +
                "WHERE status = 'PENDING' AND next_attempt_at <= NOW() " +
                "ORDER BY next_attempt_at ASC " +
                "LIMIT ? " +
                "FOR UPDATE SKIP LOCKED";

        List<UUID> candidateIds = superAdminJdbcTemplate.query(
                selectSql,
                (rs, rowNum) -> (UUID) rs.getObject("id"),
                limit
        );

        if (candidateIds.isEmpty()) {
            return List.of();
        }

        List<UUID> claimed = new ArrayList<>();
        for (UUID id : candidateIds) {
            String claimSql = "UPDATE email_outbox " +
                    "SET status = 'DISPATCHING', worker_id = ?, last_heartbeat_at = NOW(), fence_token = fence_token + 1 " +
                    "WHERE id = ? AND status = 'PENDING'";
            int updated = superAdminJdbcTemplate.update(claimSql, workerId, id);
            if (updated > 0) {
                claimed.add(id);
            }
        }

        return claimed;
    }

    public Optional<OutboxTaskDetails> getTaskDetails(UUID outboxId) {
        String sql = "SELECT id, organization_id, certificate_id, recipient_email, sender_identity, status, fence_token, attempt_count, max_attempts " +
                "FROM email_outbox WHERE id = ?";
        List<OutboxTaskDetails> list = superAdminJdbcTemplate.query(sql, (rs, rowNum) -> new OutboxTaskDetails(
                (UUID) rs.getObject("id"),
                (UUID) rs.getObject("organization_id"),
                (UUID) rs.getObject("certificate_id"),
                rs.getString("recipient_email"),
                rs.getString("sender_identity"),
                rs.getString("status"),
                rs.getLong("fence_token"),
                rs.getInt("attempt_count"),
                rs.getInt("max_attempts")
        ), outboxId);

        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    @Transactional
    public boolean renewHeartbeat(UUID outboxId, long fenceToken) {
        String sql = "UPDATE email_outbox SET last_heartbeat_at = NOW() WHERE id = ? AND fence_token = ?";
        return superAdminJdbcTemplate.update(sql, outboxId, fenceToken) > 0;
    }

    @Transactional
    public boolean markSent(UUID outboxId, String providerMessageId, long fenceToken) {
        String sql = "UPDATE email_outbox SET status = 'SENT', provider_message_id = ?, sent_at = NOW(), error_message = NULL " +
                "WHERE id = ? AND fence_token = ?";
        return superAdminJdbcTemplate.update(sql, providerMessageId, outboxId, fenceToken) > 0;
    }

    @Transactional
    public boolean recordPermanentSuppression(UUID outboxId, String suppressionReason, long fenceToken) {
        String sql = "UPDATE email_outbox SET status = 'FAILED', worker_id = NULL, error_message = ? " +
                "WHERE id = ? AND fence_token = ?";
        return superAdminJdbcTemplate.update(sql, suppressionReason, outboxId, fenceToken) > 0;
    }

    @Transactional
    public boolean recordFailure(UUID outboxId, String errorMessage, long fenceToken) {
        Optional<OutboxTaskDetails> detailsOpt = getTaskDetails(outboxId);
        if (detailsOpt.isEmpty()) {
            return false;
        }

        OutboxTaskDetails details = detailsOpt.get();
        int nextAttempt = details.attemptCount() + 1;
        boolean exhausted = nextAttempt >= details.maxAttempts();

        if (exhausted) {
            String sql = "UPDATE email_outbox SET status = 'FAILED', worker_id = NULL, attempt_count = ?, error_message = ? " +
                    "WHERE id = ? AND fence_token = ?";
            return superAdminJdbcTemplate.update(sql, nextAttempt, errorMessage, outboxId, fenceToken) > 0;
        } else {
            // Exponential backoff: (30 * 2^(nextAttempt - 1)) seconds (e.g. 30s, 60s, 120s, 240s)
            int backoffSeconds = (int) Math.min(3600, 30 * Math.pow(2, Math.max(0, nextAttempt - 1)));
            String sql = "UPDATE email_outbox SET status = 'PENDING', worker_id = NULL, attempt_count = ?, " +
                    "next_attempt_at = NOW() + (? || ' seconds')::interval, error_message = ? " +
                    "WHERE id = ? AND fence_token = ?";
            return superAdminJdbcTemplate.update(sql, nextAttempt, String.valueOf(backoffSeconds), errorMessage, outboxId, fenceToken) > 0;
        }
    }

    /**
     * Stale Outbox Recovery:
     * If worker process was killed after SES call but before committing status = 'SENT',
     * check email_logs for matching certificate_id. If found, transition to 'SENT' without re-dispatching.
     */
    @Transactional
    public boolean recoverStaleOutboxTask(UUID outboxId) {
        List<Map<String, Object>> tasks = superAdminJdbcTemplate.queryForList(
                "SELECT certificate_id, attempt_count, max_attempts FROM email_outbox WHERE id = ?",
                outboxId
        );
        if (tasks.isEmpty()) {
            return false;
        }

        UUID certificateId = (UUID) tasks.get(0).get("certificate_id");

        // Check if provider event was already recorded in email_logs
        List<Map<String, Object>> logs = superAdminJdbcTemplate.queryForList(
                "SELECT provider_message_id FROM email_logs WHERE certificate_id = ? AND event_type = 'DELIVERED'",
                certificateId
        );

        if (!logs.isEmpty()) {
            String providerMessageId = (String) logs.get(0).get("provider_message_id");
            superAdminJdbcTemplate.update(
                    "UPDATE email_outbox SET status = 'SENT', provider_message_id = ?, sent_at = NOW(), error_message = NULL WHERE id = ?",
                    providerMessageId,
                    outboxId
            );
            log.info("Recovered stale email outbox task {} from confirmed provider delivery (id: {})",
                    outboxId, providerMessageId);
            return true; // Recovered without re-dispatch
        }

        // Otherwise reschedule retry
        superAdminJdbcTemplate.update(
                "UPDATE email_outbox SET status = 'PENDING', worker_id = NULL, next_attempt_at = NOW() WHERE id = ?",
                outboxId
        );
        log.info("Rescheduled stale unconfirmed email outbox task {} for retry", outboxId);
        return false;
    }

    @Transactional
    public int recoverAllStaleTasks() {
        String sql = "SELECT id FROM email_outbox WHERE status = 'DISPATCHING' AND last_heartbeat_at < NOW() - INTERVAL '3 minutes'";
        List<UUID> staleIds = superAdminJdbcTemplate.query(sql, (rs, rowNum) -> (UUID) rs.getObject("id"));
        int recovered = 0;
        for (UUID id : staleIds) {
            try {
                recoverStaleOutboxTask(id);
                recovered++;
            } catch (Exception ex) {
                log.warn("Failed to recover stale email task {}: {}", id, ex.getMessage());
            }
        }
        return recovered;
    }

    /**
     * Tenant-scoped API methods
     */
    @Transactional(readOnly = true)
    public EmailOutboxPageResponseDto getOutboxPage(UUID organizationId, String statusFilter, int page, int size) {
        tenantContextService.applyTenantContext(organizationId);

        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(100, size));
        int offset = safePage * safeSize;

        StringBuilder whereClause = new StringBuilder(" WHERE o.organization_id = ? ");
        List<Object> params = new ArrayList<>();
        params.add(organizationId);

        if (statusFilter != null && !statusFilter.isBlank() && !"ALL".equalsIgnoreCase(statusFilter)) {
            whereClause.append(" AND o.status = ? ");
            params.add(statusFilter.trim().toUpperCase());
        }

        String countSql = "SELECT COUNT(*) FROM email_outbox o " + whereClause;
        Long totalItems = jdbcTemplate.queryForObject(countSql, Long.class, params.toArray());
        long safeTotal = totalItems != null ? totalItems : 0L;

        String querySql = "SELECT o.id, o.organization_id, o.certificate_id, o.recipient_email, o.sender_identity, " +
                "o.status, o.provider_message_id, o.attempt_count, o.max_attempts, o.error_message, " +
                "o.sent_at, o.next_attempt_at, o.created_at, " +
                "c.certificate_id as cert_code, c.recipient_name " +
                "FROM email_outbox o " +
                "LEFT JOIN certificates c ON o.certificate_id = c.id " +
                whereClause +
                " ORDER BY o.created_at DESC LIMIT ? OFFSET ?";

        List<Object> queryParams = new ArrayList<>(params);
        queryParams.add(safeSize);
        queryParams.add(offset);

        List<EmailOutboxItemDto> items = jdbcTemplate.query(querySql, (rs, rowNum) -> {
            Timestamp sentTs = rs.getTimestamp("sent_at");
            Timestamp nextTs = rs.getTimestamp("next_attempt_at");
            Timestamp createdTs = rs.getTimestamp("created_at");

            return new EmailOutboxItemDto(
                    (UUID) rs.getObject("id"),
                    (UUID) rs.getObject("organization_id"),
                    (UUID) rs.getObject("certificate_id"),
                    rs.getString("cert_code"),
                    rs.getString("recipient_name"),
                    rs.getString("recipient_email"),
                    rs.getString("sender_identity"),
                    rs.getString("status"),
                    rs.getString("provider_message_id"),
                    rs.getInt("attempt_count"),
                    rs.getInt("max_attempts"),
                    rs.getString("error_message"),
                    sentTs != null ? sentTs.toInstant() : null,
                    nextTs != null ? nextTs.toInstant() : null,
                    createdTs != null ? createdTs.toInstant() : Instant.now()
            );
        }, queryParams.toArray());

        int totalPages = (int) Math.ceil((double) safeTotal / safeSize);
        return new EmailOutboxPageResponseDto(items, safePage, safeSize, safeTotal, totalPages);
    }

    @Transactional
    public boolean retryOutboxTask(UUID organizationId, UUID outboxId) {
        tenantContextService.applyTenantContext(organizationId);

        String checkSql = "SELECT recipient_email FROM email_outbox WHERE id = ? AND organization_id = ?";
        List<String> emails = jdbcTemplate.queryForList(checkSql, String.class, outboxId, organizationId);
        if (!emails.isEmpty()) {
            String email = emails.get(0);
            if (email != null && (email.endsWith(".invalid") || email.endsWith("@unspecified.legacy.invalid"))) {
                return false;
            }
        }

        String sql = "UPDATE email_outbox " +
                "SET status = 'PENDING', worker_id = NULL, next_attempt_at = NOW(), attempt_count = 0, error_message = NULL " +
                "WHERE id = ? AND organization_id = ? AND status = 'FAILED'";
        int updated = jdbcTemplate.update(sql, outboxId, organizationId);
        return updated > 0;
    }

    @Transactional
    public boolean cancelOutboxTask(UUID organizationId, UUID outboxId) {
        tenantContextService.applyTenantContext(organizationId);

        String sql = "UPDATE email_outbox " +
                "SET status = 'CANCELLED', worker_id = NULL " +
                "WHERE id = ? AND organization_id = ? AND status IN ('PENDING', 'FAILED')";
        int updated = jdbcTemplate.update(sql, outboxId, organizationId);
        return updated > 0;
    }
}
