package com.certgen.v2.service;

import com.certgen.v2.security.TenantContextService;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Service
public class CertificateIssuanceService {

    private final JdbcTemplate jdbcTemplate;
    private final WalletService walletService;
    private final TenantContextService tenantContextService;

    public CertificateIssuanceService(
            JdbcTemplate jdbcTemplate,
            WalletService walletService,
            TenantContextService tenantContextService) {
        this.jdbcTemplate = jdbcTemplate;
        this.walletService = walletService;
        this.tenantContextService = tenantContextService;
    }

    public enum IssuanceStatus {
        ISSUED,
        SKIPPED_DUPLICATE,
        FAILED
    }

    public record IssuanceResult(
            IssuanceStatus status,
            UUID certificateId,
            String certificateCode,
            String message
    ) {}

    public static String calculateIdempotencyHash(UUID organizationId, String recipientEmail, String courseName) {
        String canonical = organizationId.toString() + ":" +
                recipientEmail.toLowerCase().trim() + ":" +
                courseName.toLowerCase().trim();
        return DigestUtils.sha256Hex(canonical);
    }

    /**
     * Issues a single certificate or detects duplicate under STRICT policy.
     */
    @Transactional
    public IssuanceResult issueCertificate(
            UUID organizationId,
            UUID templateVersionId,
            UUID batchJobId,
            UUID jobTaskId,
            String certificateCode,
            String recipientName,
            String recipientEmail,
            String courseName,
            LocalDate issueDate,
            boolean strictDuplicatePrevention
    ) {
        tenantContextService.applyTenantContext(organizationId);

        String idempotencyHash = strictDuplicatePrevention ?
                calculateIdempotencyHash(organizationId, recipientEmail, courseName) : null;

        UUID newCertId = UUID.randomUUID();

        String insertSql = "INSERT INTO certificates " +
                "(id, organization_id, template_version_id, batch_job_id, job_task_id, certificate_id, " +
                "recipient_name, recipient_email, course_name, issue_date, status, custom_fields_json, idempotency_hash) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', '{}'::jsonb, ?)";

        try {
            jdbcTemplate.execute("SAVEPOINT cert_insert_sp;");

            jdbcTemplate.update(
                    insertSql,
                    newCertId,
                    organizationId,
                    templateVersionId,
                    batchJobId,
                    jobTaskId,
                    certificateCode,
                    recipientName,
                    recipientEmail,
                    courseName,
                    issueDate,
                    idempotencyHash
            );

            jdbcTemplate.execute("RELEASE SAVEPOINT cert_insert_sp;");

            if (jobTaskId != null) {
                jdbcTemplate.update("UPDATE job_tasks SET status = 'SUCCESS', completed_at = NOW() WHERE id = ?", jobTaskId);
            }

            return new IssuanceResult(IssuanceStatus.ISSUED, newCertId, certificateCode, "Certificate issued successfully");

        } catch (DataIntegrityViolationException ex) {
            jdbcTemplate.execute("ROLLBACK TO SAVEPOINT cert_insert_sp;");

            // Check if constraint violation is on duplicate idempotency hash
            String msg = ex.getMessage() != null ? ex.getMessage() : "";
            if (msg.contains("uq_cert_configurable_idempotency") || msg.contains("23505")) {
                if (jobTaskId != null) {
                    jdbcTemplate.update(
                            "UPDATE job_tasks SET status = 'SKIPPED_DUPLICATE', error_message = 'Duplicate certificate detected under STRICT policy' WHERE id = ?",
                            jobTaskId
                    );
                }
                return new IssuanceResult(IssuanceStatus.SKIPPED_DUPLICATE, null, null, "Skipped duplicate certificate");
            }
            throw ex;
        }
    }
}
