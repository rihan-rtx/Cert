package com.certgen.v2.service;

import com.certgen.v2.dto.CertificateResponseDto;
import com.certgen.v2.dto.CertificateVerificationResponseDto;
import com.certgen.v2.dto.LayoutDefinitionDto;
import com.certgen.v2.dto.SingleCertificateIssueRequest;
import com.certgen.v2.security.TenantContextService;
import com.certgen.v2.service.pdf.PdfRenderEngineService;
import com.certgen.v2.service.storage.StorageService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

@Service
public class CertificateIssuanceService {

    private static final Logger log = LoggerFactory.getLogger(CertificateIssuanceService.class);

    private final JdbcTemplate jdbcTemplate;
    private final JdbcTemplate adminJdbcTemplate;
    private final TenantContextService tenantContextService;
    private final PdfRenderEngineService renderEngineService;
    private final StorageService storageService;
    private final ObjectMapper objectMapper;
    private final String publicVerifyBaseUrl;
    private final WalletService walletService;
    private final PricingService pricingService;
    private final EmailOutboxService emailOutboxService;
    private final OrganizationLifecycleService organizationLifecycleService;

    public CertificateIssuanceService(
            JdbcTemplate jdbcTemplate,
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate adminJdbcTemplate,
            TenantContextService tenantContextService,
            PdfRenderEngineService renderEngineService,
            StorageService storageService,
            ObjectMapper objectMapper,
            @Value("${app.verify.base-url:https://certgen.io/verify}") String publicVerifyBaseUrl,
            WalletService walletService,
            PricingService pricingService,
            EmailOutboxService emailOutboxService,
            OrganizationLifecycleService organizationLifecycleService) {
        this.jdbcTemplate = jdbcTemplate;
        this.adminJdbcTemplate = adminJdbcTemplate;
        this.tenantContextService = tenantContextService;
        this.renderEngineService = renderEngineService;
        this.storageService = storageService;
        this.objectMapper = objectMapper;
        this.publicVerifyBaseUrl = publicVerifyBaseUrl.endsWith("/")
                ? publicVerifyBaseUrl.substring(0, publicVerifyBaseUrl.length() - 1)
                : publicVerifyBaseUrl;
        this.walletService = walletService;
        this.pricingService = pricingService;
        this.emailOutboxService = emailOutboxService;
        this.organizationLifecycleService = organizationLifecycleService;
    }

    public static class DuplicateCertificateException extends RuntimeException {
        public DuplicateCertificateException(String message) {
            super(message);
        }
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
            String message) {
    }

    public static String generateCertificateCode() {
        return "CERT-" + System.currentTimeMillis() + "-" + UUID.randomUUID().toString().substring(0, 4).toUpperCase();
    }

    public static String calculateIdempotencyHash(UUID organizationId, String recipientEmail, String courseName) {
        String canonical = organizationId.toString() + ":" +
                recipientEmail.toLowerCase().trim() + ":" +
                courseName.toLowerCase().trim();
        return DigestUtils.sha256Hex(canonical);
    }

    public static String calculateEventIdempotencyHash(UUID organizationId, String recipientEmail, String eventId) {
        String canonical = organizationId.toString() + ":" +
                recipientEmail.toLowerCase().trim() + ":" +
                eventId.trim();
        return DigestUtils.sha256Hex(canonical);
    }

    /**
     * Issues an individual certificate for an organization with configurable
     * duplicate prevention.
     */
    @Transactional(noRollbackFor = DuplicateCertificateException.class)
    public CertificateResponseDto issueSingleCertificate(UUID organizationId, SingleCertificateIssueRequest request) {
        if (organizationLifecycleService != null) {
            organizationLifecycleService.validateOrganizationActive(organizationId);
        }
        tenantContextService.applyTenantContext(organizationId);

        UUID templateVersionId = resolveTemplateVersionId(organizationId, request.getTemplateVersionId(),
                request.getTemplateId());

        LocalDate issueDate = request.getIssueDate() != null ? request.getIssueDate() : LocalDate.now();
        String certCode = generateCertificateCode();

        String idempotencyHash = null;
        String policy = request.getDuplicatePolicy() != null ? request.getDuplicatePolicy().toUpperCase() : "STRICT";

        if ("STRICT".equals(policy)) {
            idempotencyHash = calculateIdempotencyHash(organizationId, request.getRecipientEmail(),
                    request.getCourseName());
        } else if ("EVENT_BASED".equals(policy) && request.getEventId() != null && !request.getEventId().isBlank()) {
            idempotencyHash = calculateEventIdempotencyHash(organizationId, request.getRecipientEmail(),
                    request.getEventId());
        }

        UUID newId = UUID.randomUUID();
        Instant now = Instant.now();

        // 1. Reserve credit for single certificate issuance
        java.math.BigDecimal creditCost = pricingService != null
                ? pricingService.getEffectiveCreditCost(organizationId, "STANDARD")
                : java.math.BigDecimal.ONE;
        walletService.reserveSingleCertificate(organizationId, creditCost, certCode);

        String customFieldsJson = "{}";
        if (request.getCustomFields() != null && !request.getCustomFields().isEmpty()) {
            try {
                customFieldsJson = objectMapper.writeValueAsString(request.getCustomFields());
            } catch (JsonProcessingException e) {
                log.warn("Failed to serialize custom fields: {}", e.getMessage());
            }
        }

        String insertSql = "INSERT INTO certificates " +
                "(id, organization_id, template_version_id, batch_job_id, job_task_id, certificate_id, " +
                "recipient_name, recipient_email, course_name, issue_date, status, custom_fields_json, idempotency_hash, created_at) "
                +
                "VALUES (?, ?, ?, NULL, NULL, ?, ?, ?, ?, ?, 'ACTIVE', ?::jsonb, ?, ?)";

        try {
            jdbcTemplate.execute("SAVEPOINT cert_single_insert_sp;");

            jdbcTemplate.update(
                    insertSql,
                    newId,
                    organizationId,
                    templateVersionId,
                    certCode,
                    request.getRecipientName().trim(),
                    request.getRecipientEmail().trim().toLowerCase(),
                    request.getCourseName().trim(),
                    issueDate,
                    customFieldsJson,
                    idempotencyHash,
                    Timestamp.from(now));

            jdbcTemplate.execute("RELEASE SAVEPOINT cert_single_insert_sp;");

            // 2. Settle credit charge on successful issuance
            walletService.settleSingleCertificate(organizationId, creditCost, certCode, true);

            // 3. Transactionally enqueue delivery to email outbox
            emailOutboxService.queueEmail(organizationId, newId, request.getRecipientEmail(), null);

            String verifyUrl = publicVerifyBaseUrl + "?certId=" + certCode;

            return new CertificateResponseDto(
                    newId,
                    organizationId,
                    templateVersionId,
                    null,
                    certCode,
                    request.getRecipientName().trim(),
                    request.getRecipientEmail().trim().toLowerCase(),
                    request.getCourseName().trim(),
                    issueDate,
                    "ACTIVE",
                    verifyUrl,
                    request.getCustomFields() != null ? new HashMap<>(request.getCustomFields()) : Map.of(),
                    now);

        } catch (DataIntegrityViolationException ex) {
            jdbcTemplate.execute("ROLLBACK TO SAVEPOINT cert_single_insert_sp;");
            // 3. Release reserved credit on duplicate failure
            walletService.settleSingleCertificate(organizationId, creditCost, certCode, false);
            String msg = ex.getMessage() != null ? ex.getMessage() : "";
            if (msg.contains("uq_cert_configurable_idempotency") || msg.contains("23505")) {
                throw new DuplicateCertificateException("A certificate has already been issued for recipient '" +
                        request.getRecipientEmail() + "' under course '" + request.getCourseName() + "' (Policy: "
                        + policy + ").");
            }
            throw ex;
        } catch (Exception ex) {
            walletService.settleSingleCertificate(organizationId, creditCost, certCode, false);
            throw ex;
        }
    }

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
            boolean strictDuplicatePrevention) {
        return issueBatchCertificate(
                organizationId,
                templateVersionId,
                batchJobId,
                jobTaskId,
                certificateCode,
                recipientName,
                recipientEmail,
                courseName,
                issueDate,
                strictDuplicatePrevention ? "STRICT" : "PERMISSIVE",
                null,
                Map.of());
    }

    /**
     * Issues a certificate from a batch task execution or detects duplicates under
     * chosen policy.
     */
    @Transactional
    public IssuanceResult issueBatchCertificate(
            UUID organizationId,
            UUID templateVersionId,
            UUID batchJobId,
            UUID jobTaskId,
            String certificateCode,
            String recipientName,
            String recipientEmail,
            String courseName,
            LocalDate issueDate,
            String policy,
            String eventId,
            Map<String, String> customFields) {
        if (organizationLifecycleService != null) {
            organizationLifecycleService.validateOrganizationActive(organizationId);
        }
        tenantContextService.applyTenantContext(organizationId);

        String idempotencyHash = null;
        if ("STRICT".equalsIgnoreCase(policy)) {
            idempotencyHash = calculateIdempotencyHash(organizationId, recipientEmail, courseName);
        } else if ("EVENT_BASED".equalsIgnoreCase(policy) && eventId != null && !eventId.isBlank()) {
            idempotencyHash = calculateEventIdempotencyHash(organizationId, recipientEmail, eventId);
        }

        UUID newCertId = UUID.randomUUID();
        String customFieldsJson = "{}";
        if (customFields != null && !customFields.isEmpty()) {
            try {
                customFieldsJson = objectMapper.writeValueAsString(customFields);
            } catch (JsonProcessingException ignored) {
            }
        }

        String insertSql = "INSERT INTO certificates " +
                "(id, organization_id, template_version_id, batch_job_id, job_task_id, certificate_id, " +
                "recipient_name, recipient_email, course_name, issue_date, status, custom_fields_json, idempotency_hash) "
                +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', ?::jsonb, ?)";

        try {
            jdbcTemplate.execute("SAVEPOINT cert_batch_insert_sp;");

            jdbcTemplate.update(
                    insertSql,
                    newCertId,
                    organizationId,
                    templateVersionId,
                    batchJobId,
                    jobTaskId,
                    certificateCode,
                    recipientName.trim(),
                    recipientEmail.trim().toLowerCase(),
                    courseName.trim(),
                    issueDate,
                    customFieldsJson,
                    idempotencyHash);

            jdbcTemplate.execute("RELEASE SAVEPOINT cert_batch_insert_sp;");

            if (jobTaskId != null) {
                jdbcTemplate.update("UPDATE job_tasks SET status = 'SUCCESS', completed_at = NOW() WHERE id = ?",
                        jobTaskId);
            }

            // Transactionally enqueue delivery to email outbox
            emailOutboxService.queueEmail(organizationId, newCertId, recipientEmail, null);

            return new IssuanceResult(IssuanceStatus.ISSUED, newCertId, certificateCode,
                    "Certificate issued successfully");

        } catch (DataIntegrityViolationException ex) {
            jdbcTemplate.execute("ROLLBACK TO SAVEPOINT cert_batch_insert_sp;");

            String msg = ex.getMessage() != null ? ex.getMessage() : "";
            if (msg.contains("uq_cert_configurable_idempotency") || msg.contains("23505")) {
                if (jobTaskId != null) {
                    jdbcTemplate.update(
                            "UPDATE job_tasks SET status = 'SKIPPED_DUPLICATE', completed_at = NOW(), error_message = ? WHERE id = ?",
                            "Skipped duplicate certificate under policy: " + policy, jobTaskId);
                }
                return new IssuanceResult(IssuanceStatus.SKIPPED_DUPLICATE, null, null,
                        "Skipped duplicate certificate under policy: " + policy);
            }
            throw ex;
        }
    }

    /**
     * Public verification endpoint (zero authentication required, safe for public
     * query).
     */
    public CertificateVerificationResponseDto verifyPublicCertificate(String certificateCode) {
        if (certificateCode == null || certificateCode.isBlank()) {
            return new CertificateVerificationResponseDto(false, null, null, null, null, null, "INVALID",
                    "Certificate ID required");
        }

        String sql = "SELECT c.certificate_id, c.recipient_name, c.course_name, c.issue_date, c.status, c.revocation_reason, o.name as org_name "
                +
                "FROM certificates c " +
                "JOIN organizations o ON c.organization_id = o.id " +
                "WHERE c.certificate_id = ?";

        try {
            return adminJdbcTemplate.queryForObject(sql, (rs, rowNum) -> {
                String certId = rs.getString("certificate_id");
                String name = rs.getString("recipient_name");
                String course = rs.getString("course_name");
                LocalDate date = rs.getDate("issue_date").toLocalDate();
                String status = rs.getString("status");
                String reason = rs.getString("revocation_reason");
                String orgName = rs.getString("org_name");

                boolean valid = "ACTIVE".equalsIgnoreCase(status);
                return new CertificateVerificationResponseDto(valid, certId, name, course, date, orgName, status,
                        reason);
            }, certificateCode.trim());
        } catch (EmptyResultDataAccessException e) {
            return new CertificateVerificationResponseDto(false, certificateCode, null, null, null, null, "NOT_FOUND",
                    "Certificate not found");
        }
    }

    @Transactional(readOnly = true)
    public CertificateResponseDto getCertificate(UUID organizationId, UUID certificateId) {
        tenantContextService.applyTenantContext(organizationId);

        String sql = "SELECT id, organization_id, template_version_id, batch_job_id, certificate_id, " +
                "recipient_name, recipient_email, course_name, issue_date, status, custom_fields_json, created_at " +
                "FROM certificates WHERE id = ? AND organization_id = ?";

        try {
            return jdbcTemplate.queryForObject(sql, new CertificateRowMapper(), certificateId, organizationId);
        } catch (EmptyResultDataAccessException e) {
            throw new IllegalArgumentException("Certificate not found: " + certificateId);
        }
    }

    @Transactional(readOnly = true)
    public CertificateResponseDto getCertificateByCode(UUID organizationId, String certificateCode) {
        tenantContextService.applyTenantContext(organizationId);

        String sql = "SELECT id, organization_id, template_version_id, batch_job_id, certificate_id, " +
                "recipient_name, recipient_email, course_name, issue_date, status, custom_fields_json, created_at " +
                "FROM certificates WHERE certificate_id = ? AND organization_id = ?";

        try {
            return jdbcTemplate.queryForObject(sql, new CertificateRowMapper(), certificateCode.trim(), organizationId);
        } catch (EmptyResultDataAccessException e) {
            throw new IllegalArgumentException("Certificate not found: " + certificateCode);
        }
    }

    @Transactional(readOnly = true)
    public List<CertificateResponseDto> listCertificates(
            UUID organizationId,
            String courseName,
            String recipientEmail,
            String status,
            int page,
            int size) {
        tenantContextService.applyTenantContext(organizationId);

        StringBuilder sql = new StringBuilder(
                "SELECT id, organization_id, template_version_id, batch_job_id, certificate_id, " +
                        "recipient_name, recipient_email, course_name, issue_date, status, custom_fields_json, created_at "
                        +
                        "FROM certificates WHERE organization_id = ? ");
        List<Object> params = new ArrayList<>();
        params.add(organizationId);

        if (courseName != null && !courseName.isBlank()) {
            sql.append("AND LOWER(course_name) LIKE ? ");
            params.add("%" + courseName.toLowerCase().trim() + "%");
        }
        if (recipientEmail != null && !recipientEmail.isBlank()) {
            sql.append("AND LOWER(recipient_email) = ? ");
            params.add(recipientEmail.toLowerCase().trim());
        }
        if (status != null && !status.isBlank()) {
            sql.append("AND status = ? ");
            params.add(status.toUpperCase().trim());
        }

        sql.append("ORDER BY created_at DESC LIMIT ? OFFSET ?");
        params.add(size > 0 ? size : 20);
        params.add(page >= 0 ? page * size : 0);

        return jdbcTemplate.query(sql.toString(), new CertificateRowMapper(), params.toArray());
    }

    /**
     * On-demand ephemeral PDF generation: NEVER stored permanently.
     */
    @Transactional(readOnly = true)
    public byte[] renderCertificatePdf(UUID organizationId, UUID certificateId) throws Exception {
        tenantContextService.applyTenantContext(organizationId);

        String sql = "SELECT c.certificate_id, c.recipient_name, c.recipient_email, c.course_name, c.issue_date, c.custom_fields_json, "
                + "v.background_file_url, v.background_type, v.layout_json "
                + "FROM certificates c "
                + "JOIN template_versions v ON c.template_version_id = v.id "
                + "WHERE c.id = ? AND c.organization_id = ?";

        return jdbcTemplate.queryForObject(sql, (rs, rowNum) -> {
            try {
                String certCode = rs.getString("certificate_id");
                String name = rs.getString("recipient_name");
                String email = rs.getString("recipient_email");
                String course = rs.getString("course_name");
                LocalDate date = rs.getDate("issue_date").toLocalDate();
                String customJson = rs.getString("custom_fields_json");
                String bgUrl = rs.getString("background_file_url");
                String bgType = rs.getString("background_type");
                String layoutJson = rs.getString("layout_json");

                return renderPdfInternal(certCode, name, email, course, date, customJson, bgUrl, bgType, layoutJson);
            } catch (Exception e) {
                throw new RuntimeException("Failed to render on-demand certificate PDF: " + e.getMessage(), e);
            }
        }, certificateId, organizationId);
    }

    /**
     * Public On-Demand PDF Streaming without permanent storage (M6.3).
     * Validates certificate existence across all organizations via
     * superAdminJdbcTemplate.
     */
    @Transactional(readOnly = true)
    public byte[] renderPublicCertificatePdf(String certificateCode) throws Exception {
        if (certificateCode == null || certificateCode.trim().isEmpty()) {
            throw new IllegalArgumentException("Certificate ID is required");
        }

        String sql = "SELECT c.certificate_id, c.recipient_name, c.recipient_email, c.course_name, c.issue_date, c.status, "
                + "c.custom_fields_json, v.background_file_url, v.background_type, v.layout_json "
                + "FROM certificates c "
                + "JOIN template_versions v ON c.template_version_id = v.id "
                + "WHERE c.certificate_id = ?";

        try {
            return adminJdbcTemplate.queryForObject(sql, (rs, rowNum) -> {
                try {
                    String certCode = rs.getString("certificate_id");
                    String name = rs.getString("recipient_name");
                    String email = rs.getString("recipient_email");
                    String course = rs.getString("course_name");
                    LocalDate date = rs.getDate("issue_date").toLocalDate();
                    String status = rs.getString("status");
                    String customJson = rs.getString("custom_fields_json");
                    String bgUrl = rs.getString("background_file_url");
                    String bgType = rs.getString("background_type");
                    String layoutJson = rs.getString("layout_json");

                    return renderPdfInternal(certCode, name, email, course, date, customJson, bgUrl, bgType,
                            layoutJson);
                } catch (Exception e) {
                    throw new RuntimeException("Failed to render on-demand certificate PDF: " + e.getMessage(), e);
                }
            }, certificateCode.trim());
        } catch (EmptyResultDataAccessException e) {
            throw new IllegalArgumentException("Certificate not found: " + certificateCode);
        }
    }

    private byte[] renderPdfInternal(
            String certCode,
            String name,
            String email,
            String course,
            LocalDate date,
            String customJson,
            String bgUrl,
            String bgType,
            String layoutJson) throws Exception {

        LayoutDefinitionDto layout = objectMapper.readValue(layoutJson, LayoutDefinitionDto.class);

        byte[] bgBytes;
        if ("CANVAS".equalsIgnoreCase(bgType) || (bgUrl != null && bgUrl.startsWith("builtin://"))
                || storageService == null) {
            try (PDDocument blankDoc = new PDDocument()) {
                blankDoc.addPage(new PDPage(new PDRectangle(842, 595)));
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                blankDoc.save(baos);
                bgBytes = baos.toByteArray();
            }
            bgType = "PDF";
        } else {
            bgBytes = storageService.loadAsset(bgUrl);
        }

        Map<String, String> dataMap = new HashMap<>();
        dataMap.put("recipient_name", name);
        dataMap.put("recipient_email", email != null ? email : "");
        dataMap.put("course_name", course);
        dataMap.put("issue_date", date != null ? date.toString() : "");
        dataMap.put("certificate_id", certCode);
        dataMap.put("verification_url", publicVerifyBaseUrl + "?certId=" + certCode);
        dataMap.put("watermark", "Certificate ID: " + certCode);

        if (customJson != null && !customJson.isBlank()) {
            try {
                Map<String, Object> custom = objectMapper.readValue(customJson, new TypeReference<>() {
                });
                custom.forEach((k, v) -> dataMap.put(k, String.valueOf(v)));
            } catch (Exception ignored) {
            }
        }

        return renderEngineService.renderCertificate(bgBytes, bgType, layout, dataMap);
    }

    private UUID resolveTemplateVersionId(UUID organizationId, UUID templateVersionId, UUID templateId) {
        if (templateVersionId != null) {
            return templateVersionId;
        }
        if (templateId != null) {
            try {
                return jdbcTemplate.queryForObject(
                        "SELECT current_version_id FROM templates WHERE id = ? AND organization_id = ? AND is_archived = FALSE",
                        UUID.class,
                        templateId, organizationId);
            } catch (EmptyResultDataAccessException e) {
                throw new IllegalArgumentException("Template not found or has no active version: " + templateId);
            }
        }

        // Default to latest active template version
        try {
            return jdbcTemplate.queryForObject(
                    "SELECT current_version_id FROM templates WHERE organization_id = ? AND is_archived = FALSE AND current_version_id IS NOT NULL ORDER BY created_at DESC LIMIT 1",
                    UUID.class,
                    organizationId);
        } catch (EmptyResultDataAccessException e) {
            throw new IllegalArgumentException(
                    "No active templates found for organization. Please create a template first.");
        }
    }

    private class CertificateRowMapper implements RowMapper<CertificateResponseDto> {
        @Override
        public CertificateResponseDto mapRow(ResultSet rs, int rowNum) throws SQLException {
            UUID id = (UUID) rs.getObject("id");
            UUID orgId = (UUID) rs.getObject("organization_id");
            UUID verId = (UUID) rs.getObject("template_version_id");
            UUID batchId = (UUID) rs.getObject("batch_job_id");
            String certCode = rs.getString("certificate_id");
            String name = rs.getString("recipient_name");
            String email = rs.getString("recipient_email");
            String course = rs.getString("course_name");
            LocalDate date = rs.getDate("issue_date").toLocalDate();
            String status = rs.getString("status");
            Instant created = rs.getTimestamp("created_at").toInstant();

            Map<String, Object> customFields = Map.of();
            String customJson = rs.getString("custom_fields_json");
            if (customJson != null && !customJson.isBlank()) {
                try {
                    customFields = objectMapper.readValue(customJson, new TypeReference<>() {
                    });
                } catch (Exception ignored) {
                }
            }

            String verifyUrl = publicVerifyBaseUrl + "?certId=" + certCode;

            return new CertificateResponseDto(
                    id, orgId, verId, batchId, certCode, name, email, course, date, status, verifyUrl, customFields,
                    created);
        }
    }
}
