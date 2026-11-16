package com.certgen.v2.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

@Component
public class V1CertificateTransformer {

    private final ObjectMapper objectMapper;

    public V1CertificateTransformer(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public enum MigrationSubcategory {
        MIGRATED_STANDARD,
        MIGRATED_SANITIZED_EMAIL,
        MIGRATED_ORPHAN_TEMPLATE,
        MIGRATED_SANITIZED_AND_ORPHAN
    }

    public record TransformedCertificate(
            int sourcePk,
            String certificateId,
            String recipientName,
            String recipientEmail,
            boolean legacyEmailMissing,
            String courseName,
            LocalDate issueDate,
            UUID templateVersionId,
            UUID organizationId,
            String status,
            Map<String, Object> customFields,
            String customFieldsJson,
            MigrationSubcategory subcategory,
            String canonicalHash
    ) {}

    /**
     * Transforms a legacy MySQL certificate row into a target v2 certificate representation.
     */
    public TransformedCertificate transform(
            int id,
            String certificateId,
            String name,
            String course,
            Date date,
            String email,
            Integer templateId,
            UUID organizationId,
            UUID defaultTemplateVersionId,
            UUID nullFallbackTemplateVersionId,
            Map<Integer, UUID> legacyTemplateMap) throws Exception {

        if (certificateId == null || certificateId.isBlank()) {
            throw new IllegalArgumentException("certificate_id cannot be null or blank");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("student name cannot be null or blank");
        }
        if (course == null || course.isBlank()) {
            throw new IllegalArgumentException("course name cannot be null or blank");
        }
        if (date == null) {
            throw new IllegalArgumentException("issue date cannot be null");
        }

        String certCode = certificateId.trim();
        String studentName = name.trim();
        String courseName = course.trim();
        LocalDate issueDate = date.toLocalDate();

        // 1. Missing-Email Sanitization (RFC 5322 & RFC 2606 .invalid placeholder)
        boolean emailMissing = (email == null || email.trim().isEmpty());
        String recipientEmail;
        if (emailMissing) {
            String fullSha256Hex = DigestUtils.sha256Hex(certCode);
            recipientEmail = "no-email-" + fullSha256Hex + "@unspecified.legacy.invalid";
        } else {
            recipientEmail = email.trim().toLowerCase();
        }

        // 2. Dynamic Template Resolution
        UUID resolvedVersionId;
        boolean orphanFallback = false;

        if (templateId == null || templateId <= 0) {
            // Verified legacy v1 fallback: NULL, 0, or negative template_id maps to Default Template (DownloadServlet.java:28)
            resolvedVersionId = defaultTemplateVersionId;
        } else if (legacyTemplateMap.containsKey(templateId)) {
            // Existing positive template ID mapped to its corresponding v2 template version
            resolvedVersionId = legacyTemplateMap.get(templateId);
        } else {
            // Orphaned positive template ID: maps to dedicated Legacy Null Fallback Template (PDFGenerator.java:135-144)
            resolvedVersionId = nullFallbackTemplateVersionId;
            orphanFallback = true;
        }

        // 3. Subcategory Determination
        MigrationSubcategory subcategory;
        if (!emailMissing && !orphanFallback) {
            subcategory = MigrationSubcategory.MIGRATED_STANDARD;
        } else if (emailMissing && !orphanFallback) {
            subcategory = MigrationSubcategory.MIGRATED_SANITIZED_EMAIL;
        } else if (!emailMissing && orphanFallback) {
            subcategory = MigrationSubcategory.MIGRATED_ORPHAN_TEMPLATE;
        } else {
            subcategory = MigrationSubcategory.MIGRATED_SANITIZED_AND_ORPHAN;
        }

        // 4. Custom Metadata JSON
        Map<String, Object> customFields = new HashMap<>();
        customFields.put("legacy_source_pk", id);
        customFields.put("legacy_email_missing", emailMissing);
        if (templateId != null) {
            customFields.put("legacy_template_id", templateId);
        }
        if (orphanFallback) {
            customFields.put("orphan_template_fallback", true);
        }
        String customFieldsJson = objectMapper.writeValueAsString(customFields);

        // 5. Canonical String & Deterministic Checksum
        String canonicalString = buildCanonicalString(
                certCode,
                studentName,
                recipientEmail,
                emailMissing,
                courseName,
                issueDate,
                resolvedVersionId,
                organizationId,
                "ACTIVE",
                id,
                templateId != null ? templateId : -1,
                orphanFallback
        );
        String canonicalHash = DigestUtils.sha256Hex(canonicalString);

        return new TransformedCertificate(
                id,
                certCode,
                studentName,
                recipientEmail,
                emailMissing,
                courseName,
                issueDate,
                resolvedVersionId,
                organizationId,
                "ACTIVE",
                customFields,
                customFieldsJson,
                subcategory,
                canonicalHash
        );
    }

    /**
     * Builds an unambiguous, length-prefixed canonical UTF-8 string for deterministic hashing and equality comparison.
     */
    public String buildCanonicalString(
            String certId,
            String name,
            String email,
            boolean emailMissing,
            String course,
            LocalDate date,
            UUID templateVersionId,
            UUID organizationId,
            String status,
            int sourcePk,
            int legacyTemplateId,
            boolean orphanFallback) {

        return "cert_id=" + lenPrefix(certId) +
                "|name=" + lenPrefix(name) +
                "|email=" + lenPrefix(email) +
                "|email_missing=" + emailMissing +
                "|course=" + lenPrefix(course) +
                "|date=" + (date != null ? date.toString() : "<NULL>") +
                "|template_version=" + (templateVersionId != null ? templateVersionId.toString() : "<NULL>") +
                "|org_id=" + (organizationId != null ? organizationId.toString() : "<NULL>") +
                "|status=" + lenPrefix(status) +
                "|source_pk=" + sourcePk +
                "|source_template_id=" + legacyTemplateId +
                "|orphan_fallback=" + orphanFallback;
    }

    private String lenPrefix(String val) {
        if (val == null) return "0:<NULL>";
        return val.length() + ":" + val;
    }
}
