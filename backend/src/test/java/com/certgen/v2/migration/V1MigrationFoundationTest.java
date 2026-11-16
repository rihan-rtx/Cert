package com.certgen.v2.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.codec.digest.DigestUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Date;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

public class V1MigrationFoundationTest {

    private V1CertificateTransformer transformer;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private final UUID orgId = UUID.randomUUID();
    private final UUID defaultTemplateVersionId = UUID.randomUUID();
    private final UUID nullFallbackTemplateVersionId = UUID.randomUUID();
    private final UUID javalutionTemplateVersionId = UUID.randomUUID();
    private final UUID customTemplateVersionId = UUID.randomUUID();

    private Map<Integer, UUID> templateMap;

    @BeforeEach
    void setUp() {
        transformer = new V1CertificateTransformer(objectMapper);
        templateMap = Map.of(
                1, defaultTemplateVersionId,
                2, javalutionTemplateVersionId,
                5, customTemplateVersionId
        );
    }

    @Test
    @DisplayName("Transforms standard certificate with valid email and mapped template")
    void testStandardCertificateTransformation() throws Exception {
        var result = transformer.transform(
                101,
                "CERT-2026-0001",
                "Alice Smith",
                "Java Masterclass",
                Date.valueOf("2026-05-15"),
                "ALICE@Example.com",
                2,
                orgId,
                defaultTemplateVersionId,
                nullFallbackTemplateVersionId,
                templateMap
        );

        assertEquals("CERT-2026-0001", result.certificateId());
        assertEquals("Alice Smith", result.recipientName());
        assertEquals("alice@example.com", result.recipientEmail());
        assertFalse(result.legacyEmailMissing());
        assertEquals(javalutionTemplateVersionId, result.templateVersionId());
        assertEquals(V1CertificateTransformer.MigrationSubcategory.MIGRATED_STANDARD, result.subcategory());
        assertNotNull(result.canonicalHash());
    }

    @Test
    @DisplayName("Deterministic full 64-char SHA-256 synthetic email generated for missing/blank emails")
    void testMissingEmailSanitization() throws Exception {
        String certId = "CERT-SPECIAL-999";
        String expectedHash = DigestUtils.sha256Hex(certId);
        String expectedSyntheticEmail = "no-email-" + expectedHash + "@unspecified.legacy.invalid";

        var resultNullEmail = transformer.transform(
                102,
                certId,
                "Bob Jones",
                "Cloud Architecture",
                Date.valueOf("2026-06-01"),
                null,
                1,
                orgId,
                defaultTemplateVersionId,
                nullFallbackTemplateVersionId,
                templateMap
        );

        assertTrue(resultNullEmail.legacyEmailMissing());
        assertEquals(expectedSyntheticEmail, resultNullEmail.recipientEmail());
        assertEquals(100, resultNullEmail.recipientEmail().length());
        assertTrue(resultNullEmail.recipientEmail().endsWith("@unspecified.legacy.invalid"));
        assertEquals(V1CertificateTransformer.MigrationSubcategory.MIGRATED_SANITIZED_EMAIL, resultNullEmail.subcategory());

        // Blank email
        var resultBlankEmail = transformer.transform(
                103,
                certId,
                "Bob Jones",
                "Cloud Architecture",
                Date.valueOf("2026-06-01"),
                "   ",
                1,
                orgId,
                defaultTemplateVersionId,
                nullFallbackTemplateVersionId,
                templateMap
        );
        assertEquals(expectedSyntheticEmail, resultBlankEmail.recipientEmail());
    }

    @Test
    @DisplayName("Non-positive and NULL template IDs map strictly to Default Template")
    void testNonPositiveAndNullTemplateFallback() throws Exception {
        // NULL template_id
        var nullTid = transformer.transform(
                201, "CERT-NULL-TID", "Charlie", "DevOps",
                Date.valueOf("2026-01-10"), "c@example.com", null,
                orgId, defaultTemplateVersionId, nullFallbackTemplateVersionId, templateMap
        );
        assertEquals(defaultTemplateVersionId, nullTid.templateVersionId());
        assertFalse(nullTid.customFields().containsKey("orphan_template_fallback"));

        // Zero template_id
        var zeroTid = transformer.transform(
                202, "CERT-ZERO-TID", "Charlie", "DevOps",
                Date.valueOf("2026-01-10"), "c@example.com", 0,
                orgId, defaultTemplateVersionId, nullFallbackTemplateVersionId, templateMap
        );
        assertEquals(defaultTemplateVersionId, zeroTid.templateVersionId());

        // Negative template_id
        var negTid = transformer.transform(
                203, "CERT-NEG-TID", "Charlie", "DevOps",
                Date.valueOf("2026-01-10"), "c@example.com", -5,
                orgId, defaultTemplateVersionId, nullFallbackTemplateVersionId, templateMap
        );
        assertEquals(defaultTemplateVersionId, negTid.templateVersionId());
    }

    @Test
    @DisplayName("Orphaned positive template ID maps to Legacy Null Fallback Template and sets metadata")
    void testOrphanedPositiveTemplateFallback() throws Exception {
        int orphanId = 999; // not in templateMap
        var result = transformer.transform(
                301, "CERT-ORPHAN", "David Miller", "Cybersecurity",
                Date.valueOf("2026-03-20"), "d@example.com", orphanId,
                orgId, defaultTemplateVersionId, nullFallbackTemplateVersionId, templateMap
        );

        assertEquals(nullFallbackTemplateVersionId, result.templateVersionId());
        assertEquals(V1CertificateTransformer.MigrationSubcategory.MIGRATED_ORPHAN_TEMPLATE, result.subcategory());
        assertEquals(true, result.customFields().get("orphan_template_fallback"));
        assertEquals(orphanId, result.customFields().get("legacy_template_id"));
    }

    @Test
    @DisplayName("Certificate with both missing email and orphaned template is classified under MIGRATED_SANITIZED_AND_ORPHAN")
    void testSanitizedEmailAndOrphanTemplateCombined() throws Exception {
        var result = transformer.transform(
                401, "CERT-BOTH", "Eve White", "Data Science",
                Date.valueOf("2026-04-12"), null, 888,
                orgId, defaultTemplateVersionId, nullFallbackTemplateVersionId, templateMap
        );

        assertTrue(result.legacyEmailMissing());
        assertEquals(nullFallbackTemplateVersionId, result.templateVersionId());
        assertEquals(V1CertificateTransformer.MigrationSubcategory.MIGRATED_SANITIZED_AND_ORPHAN, result.subcategory());
    }

    @Test
    @DisplayName("Structural validation rejects records missing mandatory fields")
    void testStructuralValidationFailures() {
        assertThrows(IllegalArgumentException.class, () -> transformer.transform(
                1, "", "Name", "Course", Date.valueOf("2026-01-01"), "e@e.com", 1,
                orgId, defaultTemplateVersionId, nullFallbackTemplateVersionId, templateMap
        ));

        assertThrows(IllegalArgumentException.class, () -> transformer.transform(
                1, "CERT-1", "", "Course", Date.valueOf("2026-01-01"), "e@e.com", 1,
                orgId, defaultTemplateVersionId, nullFallbackTemplateVersionId, templateMap
        ));

        assertThrows(IllegalArgumentException.class, () -> transformer.transform(
                1, "CERT-1", "Name", "   ", Date.valueOf("2026-01-01"), "e@e.com", 1,
                orgId, defaultTemplateVersionId, nullFallbackTemplateVersionId, templateMap
        ));

        assertThrows(IllegalArgumentException.class, () -> transformer.transform(
                1, "CERT-1", "Name", "Course", null, "e@e.com", 1,
                orgId, defaultTemplateVersionId, nullFallbackTemplateVersionId, templateMap
        ));
    }
}
