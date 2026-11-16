package com.certgen.v2.migration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.service.EmailOutboxService;
import com.certgen.v2.service.EmailOutboxWorker;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.codec.digest.DigestUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

public class V1DataMigrationRunnerIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private V1DataMigrationRunner migrationRunner;

    @Autowired
    private LegacyTemplateDiscoveryService templateDiscoveryService;

    @Autowired
    private MigrationConflictLogger conflictLogger;

    @Autowired
    private MigrationCheckpointService checkpointService;

    @Autowired
    private EmailOutboxService emailOutboxService;

    @Autowired
    private EmailOutboxWorker emailOutboxWorker;

    @Autowired
    private MigrationProperties properties;

    @Autowired
    private ObjectMapper objectMapper;

    private Connection legacyConn;
    private Path tempAssetsDir;

    @BeforeEach
    void setUpLegacyDatabaseAndAssets() throws Exception {
        // Clean up test data from PostgreSQL to ensure clean test isolation without impacting other test suites
        adminJdbcTemplate.update("DELETE FROM email_outbox WHERE organization_id IN (SELECT id FROM organizations WHERE slug IN ('legacy-org', 'legacy-organization') OR slug LIKE 'org-%')");
        adminJdbcTemplate.update("DELETE FROM certificates WHERE organization_id IN (SELECT id FROM organizations WHERE slug IN ('legacy-org', 'legacy-organization') OR slug LIKE 'org-%')");
        adminJdbcTemplate.update("UPDATE templates SET current_version_id = NULL WHERE organization_id IN (SELECT id FROM organizations WHERE slug IN ('legacy-org', 'legacy-organization') OR slug LIKE 'org-%')");
        adminJdbcTemplate.update("DELETE FROM template_versions WHERE organization_id IN (SELECT id FROM organizations WHERE slug IN ('legacy-org', 'legacy-organization') OR slug LIKE 'org-%')");
        adminJdbcTemplate.update("DELETE FROM templates WHERE organization_id IN (SELECT id FROM organizations WHERE slug IN ('legacy-org', 'legacy-organization') OR slug LIKE 'org-%')");
        adminJdbcTemplate.update("DELETE FROM migration_checkpoints");
        adminJdbcTemplate.update("DELETE FROM internal_security.migration_conflicts");
        adminJdbcTemplate.update("DELETE FROM wallets WHERE organization_id IN (SELECT id FROM organizations WHERE slug IN ('legacy-org', 'legacy-organization') OR slug LIKE 'org-%')");
        adminJdbcTemplate.update("DELETE FROM users WHERE organization_id IN (SELECT id FROM organizations WHERE slug IN ('legacy-org', 'legacy-organization') OR slug LIKE 'org-%')");
        adminJdbcTemplate.update("DELETE FROM organizations WHERE slug IN ('legacy-org', 'legacy-organization') OR slug LIKE 'org-%'");

        // Create an in-memory H2 database in MySQL compatibility mode as the legacy source
        String legacyDbUrl = "jdbc:h2:mem:legacy_certgen_" + UUID.randomUUID().toString().replace("-", "") + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
        legacyConn = DriverManager.getConnection(legacyDbUrl, "sa", "");

        try (Statement stmt = legacyConn.createStatement()) {
            stmt.execute("CREATE TABLE admin (username VARCHAR(50) PRIMARY KEY, password VARCHAR(255) NOT NULL)");
            stmt.execute("CREATE TABLE templates (id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(255) NOT NULL, logo_path VARCHAR(255), background_image VARCHAR(255), content_text TEXT)");
            stmt.execute("CREATE TABLE certificates (id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(255) NOT NULL, course VARCHAR(255) NOT NULL, date DATE NOT NULL, certificate_id VARCHAR(50) UNIQUE NOT NULL, email VARCHAR(255), template_id INT)");
        }

        tempAssetsDir = Files.createTempDirectory("legacy_assets_test");
        properties.setLegacyAssetsDir(tempAssetsDir.toString());
        properties.setLegacyAdminEmail("migrated-admin@test.local");
        properties.setAllowMissingAssets(false);
        properties.setChunkSize(2); // Keyset chunking with size 2 to thoroughly test multi-chunk boundary logic
    }

    @AfterEach
    void cleanUp() throws Exception {
        if (legacyConn != null && !legacyConn.isClosed()) {
            legacyConn.close();
        }
        if (tempAssetsDir != null && Files.exists(tempAssetsDir)) {
            Files.walk(tempAssetsDir)
                    .sorted((a, b) -> b.compareTo(a))
                    .map(Path::toFile)
                    .forEach(File::delete);
        }
    }

    @Test
    @DisplayName("Flyway V1_2: Targeted partial unique index enforces uniqueness on synthetic emails while allowing duplicate real emails")
    void testPartialUniqueIndexForSyntheticEmails() {
        UUID orgId = createTestOrganization("Org Synthetic Test", "org-synth-" + UUID.randomUUID());
        UUID templateVersionId = createTestTemplateVersion(orgId);

        String realEmail = "duplicate.student@university.edu";

        // Insert first certificate with real email
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date, status, custom_fields_json) " +
                        "VALUES (?, ?, ?, 'CERT-REAL-001', 'Alice', ?, 'Course 1', '2026-01-01', 'ACTIVE', '{}'::jsonb)",
                UUID.randomUUID(), orgId, templateVersionId, realEmail
        );

        // Insert second certificate with the SAME real email (must succeed: real emails are NOT unique)
        assertDoesNotThrow(() -> {
            adminJdbcTemplate.update(
                    "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date, status, custom_fields_json) " +
                            "VALUES (?, ?, ?, 'CERT-REAL-002', 'Alice', ?, 'Course 2', '2026-02-01', 'ACTIVE', '{}'::jsonb)",
                    UUID.randomUUID(), orgId, templateVersionId, realEmail
            );
        });

        // Insert first certificate with synthetic email
        String syntheticEmail = "no-email-abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789@unspecified.legacy.invalid";
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date, status, custom_fields_json) " +
                        "VALUES (?, ?, ?, 'CERT-SYNTH-001', 'Bob', ?, 'Course 1', '2026-01-01', 'ACTIVE', '{}'::jsonb)",
                UUID.randomUUID(), orgId, templateVersionId, syntheticEmail
        );

        // Attempt to insert duplicate synthetic email (must fail with unique violation on uq_certs_synthetic_placeholder)
        assertThrows(DuplicateKeyException.class, () -> {
            adminJdbcTemplate.update(
                    "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date, status, custom_fields_json) " +
                            "VALUES (?, ?, ?, 'CERT-SYNTH-002', 'Charlie', ?, 'Course 2', '2026-02-01', 'ACTIVE', '{}'::jsonb)",
                    UUID.randomUUID(), orgId, templateVersionId, syntheticEmail
            );
        });
    }

    @Test
    @DisplayName("Stage 1 Template Discovery: Registers Default, Jav(a)lution, Custom, and independent Null Fallback")
    void testLegacyTemplateDiscovery() throws Exception {
        UUID orgId = createTestOrganization("Org Discovery Test", "org-disc-" + UUID.randomUUID());

        // Create sample asset in temp assets dir
        Path sampleAsset = tempAssetsDir.resolve("summit_bg.png");
        Files.write(sampleAsset, new byte[]{0x12, 0x34, 0x56, 0x78});

        try (Statement stmt = legacyConn.createStatement()) {
            stmt.execute("INSERT INTO templates (id, name, logo_path, background_image, content_text) VALUES " +
                    "(1, 'Default Template', NULL, NULL, 'This is proudly presented to'), " +
                    "(2, 'Jav(a)lution Certificate Template', NULL, NULL, 'Specialized hackathon text'), " +
                    "(3, 'Annual Summit 2026', NULL, 'summit_bg.png', 'For speaking at summit')");
        }

        var mapping = templateDiscoveryService.discoverAndRegisterTemplates(legacyConn, orgId);

        assertNotNull(mapping.nullFallbackTemplateVersionId());
        assertNotNull(mapping.defaultTemplateVersionId());
        assertEquals(3, mapping.legacyIdToVersionMap().size());

        // Verify Default Template Version has Title DEFAULT TEMPLATE
        Map<String, Object> defaultVer = adminJdbcTemplate.queryForMap(
                "SELECT layout_json FROM template_versions WHERE id = ?",
                mapping.defaultTemplateVersionId()
        );
        assertTrue(String.valueOf(defaultVer.get("layout_json")).contains("DEFAULT TEMPLATE"));

        // Verify Null Fallback Version has Title CERTIFICATE OF COMPLETION
        Map<String, Object> nullVer = adminJdbcTemplate.queryForMap(
                "SELECT layout_json FROM template_versions WHERE id = ?",
                mapping.nullFallbackTemplateVersionId()
        );
        assertTrue(String.valueOf(nullVer.get("layout_json")).contains("CERTIFICATE OF COMPLETION"));
        assertNotEquals(mapping.defaultTemplateVersionId(), mapping.nullFallbackTemplateVersionId());
    }

    @Test
    @DisplayName("Stage 1 Asset Failure: Missing assets halt migration by default, succeed with allow-missing-assets=true")
    void testMissingAssetBehavior() throws Exception {
        UUID orgId = createTestOrganization("Org Missing Asset Test", "org-asset-" + UUID.randomUUID());

        try (Statement stmt = legacyConn.createStatement()) {
            stmt.execute("INSERT INTO templates (id, name, logo_path, background_image, content_text) VALUES " +
                    "(10, 'Custom With Missing Background', NULL, 'non_existent_bg.png', 'Content')");
        }

        // Default: allowMissingAssets is false -> must fail fast
        properties.setAllowMissingAssets(false);
        assertThrows(IllegalStateException.class, () ->
                templateDiscoveryService.discoverAndRegisterTemplates(legacyConn, orgId)
        );

        // Override: allowMissingAssets is true -> must register as DEGRADED_ASSET_MISSING
        properties.setAllowMissingAssets(true);
        var mapping = templateDiscoveryService.discoverAndRegisterTemplates(legacyConn, orgId);
        assertEquals("DEGRADED_ASSET_MISSING", mapping.templateStatusMap().get(10));
    }

    @Test
    @DisplayName("Stage 1 Template Restart Safety: Identical fingerprint reuses version, conflicting fingerprint halts")
    void testTemplateFingerprintSafety() throws Exception {
        UUID orgId = createTestOrganization("Org Fingerprint Test", "org-fp-" + UUID.randomUUID());

        try (Statement stmt = legacyConn.createStatement()) {
            stmt.execute("INSERT INTO templates (id, name, logo_path, background_image, content_text) VALUES " +
                    "(1, 'Default Template', NULL, NULL, 'Original Text')");
        }

        // First run
        var mapping1 = templateDiscoveryService.discoverAndRegisterTemplates(legacyConn, orgId);
        UUID firstVerId = mapping1.defaultTemplateVersionId();

        // Second run with identical content (safe restart) -> reuses existing version ID
        var mapping2 = templateDiscoveryService.discoverAndRegisterTemplates(legacyConn, orgId);
        assertEquals(firstVerId, mapping2.defaultTemplateVersionId());

        // Now modify the source template content in MySQL (fingerprint change conflict)
        try (Statement stmt = legacyConn.createStatement()) {
            stmt.execute("UPDATE templates SET content_text = 'Tampered Content Text' WHERE id = 1");
        }

        // Run again -> must detect TEMPLATE_CONFIGURATION_CONFLICT, halt, and durably log conflict
        assertThrows(IllegalStateException.class, () ->
                templateDiscoveryService.discoverAndRegisterTemplates(legacyConn, orgId)
        );

        // Verify conflict was durably recorded in internal_security.migration_conflicts
        List<Map<String, Object>> conflicts = adminJdbcTemplate.queryForList(
                "SELECT certificate_id, failure_reason FROM internal_security.migration_conflicts WHERE certificate_id = 'TEMPLATE-1'"
        );
        assertFalse(conflicts.isEmpty());
        assertTrue(String.valueOf(conflicts.get(0).get("failure_reason")).contains("Template configuration conflict"));
    }

    @Test
    @DisplayName("End-to-End Migration Runner: Keyset pagination, checkpoint persistence, and restartability")
    void testEndToEndMigrationAndRestartability() throws Exception {
        // Seed legacy admin
        try (Statement stmt = legacyConn.createStatement()) {
            stmt.execute("INSERT INTO admin (username, password) VALUES ('legacy_admin', 'secret123')");
            stmt.execute("INSERT INTO templates (id, name, logo_path, background_image, content_text) VALUES " +
                    "(1, 'Default Template', NULL, NULL, 'Presented to'), " +
                    "(2, 'Jav(a)lution Certificate', NULL, NULL, 'Hackathon')");
            stmt.execute("INSERT INTO certificates (id, name, course, date, certificate_id, email, template_id) VALUES " +
                    "(1, 'Student One', 'CS101', '2026-01-10', 'CERT-V1-001', 'one@univ.edu', 1), " +
                    "(2, 'Student Two', 'CS102', '2026-01-11', 'CERT-V1-002', 'two@univ.edu', 2), " +
                    "(3, 'Student Three', 'CS103', '2026-01-12', 'CERT-V1-003', NULL, 1), " +
                    "(4, 'Student Four', 'CS104', '2026-01-13', 'CERT-V1-004', '   ', 99), " + // missing email AND orphan template
                    "(5, 'Student Five', 'CS105', '2026-01-14', 'CERT-V1-005', 'five@univ.edu', 0), " + // 0 template -> Default
                    "(6, 'Student Six', 'CS106', '2026-01-15', 'CERT-V1-006', 'six@univ.edu', -1)"); // -1 template -> Default
        }

        // 1. First Migration Run (chunk size = 2 -> 3 chunks executed)
        var result1 = migrationRunner.runMigration(legacyConn);
        assertTrue(result1.success());
        assertEquals(6, result1.totalSourceProcessed());
        assertEquals(6, result1.migratedNew());
        assertEquals(0, result1.skippedIdentical());
        assertEquals(0, result1.conflicts());
        assertEquals(0, result1.rejected());

        // Verify subcategory breakdown
        assertEquals(4, result1.migratedStandard()); // Cert 1, 2, 5, 6
        assertEquals(1, result1.migratedSanitizedEmail()); // Cert 3
        assertEquals(0, result1.migratedOrphanTemplate());
        assertEquals(1, result1.migratedSanitizedAndOrphan()); // Cert 4
        assertEquals(6, result1.lastSourceId());

        // Verify Checkpoint in database
        var cp = checkpointService.getCheckpoint("v1_certificates");
        assertTrue(cp.isPresent());
        assertEquals(6, cp.get().lastSourceId());
        assertEquals(6, cp.get().recordsProcessed());
        assertEquals("COMPLETED", cp.get().status());

        // Verify Legacy Administrator migration: ORG_ADMIN, BCrypt 12
        List<Map<String, Object>> adminUsers = adminJdbcTemplate.queryForList(
                "SELECT email, role, status, password_hash FROM users WHERE email = ?",
                properties.getLegacyAdminEmail()
        );
        assertEquals(1, adminUsers.size());
        assertEquals("ORG_ADMIN", adminUsers.get(0).get("role"));
        assertEquals("ACTIVE", adminUsers.get(0).get("status"));
        String hash = String.valueOf(adminUsers.get(0).get("password_hash"));
        assertTrue(hash.startsWith("$2a$12$") || hash.startsWith("$2b$12$"));

        // Verify Cert 3 and Cert 4 synthetic emails in PostgreSQL
        Map<String, Object> cert3 = adminJdbcTemplate.queryForMap(
                "SELECT recipient_email, custom_fields_json FROM certificates WHERE certificate_id = 'CERT-V1-003'"
        );
        String expectedEmail3 = "no-email-" + DigestUtils.sha256Hex("CERT-V1-003") + "@unspecified.legacy.invalid";
        assertEquals(expectedEmail3, cert3.get("recipient_email"));
        JsonNode node3 = objectMapper.readTree(String.valueOf(cert3.get("custom_fields_json")));
        assertTrue(node3.get("legacy_email_missing").asBoolean());

        // Verify Cert 4 mapped to null fallback with orphan_template_fallback flag
        Map<String, Object> cert4 = adminJdbcTemplate.queryForMap(
                "SELECT template_version_id, custom_fields_json FROM certificates WHERE certificate_id = 'CERT-V1-004'"
        );
        JsonNode node4 = objectMapper.readTree(String.valueOf(cert4.get("custom_fields_json")));
        assertTrue(node4.get("orphan_template_fallback").asBoolean());
        assertEquals(99, node4.get("legacy_template_id").asInt());

        // 2. Second Migration Run (Restartability from checkpoint):
        // Since checkpoint was at 6 and source has 6 rows, resuming must process 0 records
        var resultRestart = migrationRunner.runMigration(legacyConn);
        assertTrue(resultRestart.success());
        assertEquals(0, resultRestart.totalSourceProcessed());
        assertEquals(0, resultRestart.migratedNew());
        assertEquals(0, resultRestart.skippedIdentical());

        // 3. Third Migration Run (Full Re-scan from start):
        // Resetting checkpoint simulates a full re-scan. All 6 existing records must be SKIPPED_IDENTICAL
        adminJdbcTemplate.update("UPDATE migration_checkpoints SET last_source_id = 0 WHERE migration_name = 'v1_certificates'");
        var resultRescan = migrationRunner.runMigration(legacyConn);
        assertTrue(resultRescan.success());
        assertEquals(6, resultRescan.totalSourceProcessed());
        assertEquals(0, resultRescan.migratedNew()); // No new inserts
        assertEquals(6, resultRescan.skippedIdentical()); // All 6 recognized as identical
        assertEquals(0, resultRescan.conflicts());
    }

    @Test
    @DisplayName("Conflict Detection & Rollback: Divergent field causes chunk rollback and durable conflict persistence")
    void testConflictDetectionAndRollback() throws Exception {
        try (Statement stmt = legacyConn.createStatement()) {
            stmt.execute("INSERT INTO templates (id, name, logo_path, background_image, content_text) VALUES " +
                    "(1, 'Default Template', NULL, NULL, 'Text')");
            stmt.execute("INSERT INTO certificates (id, name, course, date, certificate_id, email, template_id) VALUES " +
                    "(1, 'Student Orig', 'Course A', '2026-01-01', 'CERT-CONFLICT-01', 'orig@univ.edu', 1)");
        }

        // Run initial migration
        var res1 = migrationRunner.runMigration(legacyConn);
        assertEquals(1, res1.migratedNew());

        // Tamper with the certificate in PostgreSQL target (simulate external data mutation or collision)
        adminJdbcTemplate.update(
                "UPDATE certificates SET recipient_name = 'TAMPERED NAME' WHERE certificate_id = 'CERT-CONFLICT-01'"
        );

        // Reset checkpoint so runner compares the row again
        adminJdbcTemplate.update("UPDATE migration_checkpoints SET last_source_id = 0 WHERE migration_name = 'v1_certificates'");

        // Migration must detect conflict, rollback, and persist conflict entry in internal_security
        assertThrows(IllegalStateException.class, () -> migrationRunner.runMigration(legacyConn));

        List<Map<String, Object>> conflicts = adminJdbcTemplate.queryForList(
                "SELECT certificate_id, failure_reason FROM internal_security.migration_conflicts WHERE certificate_id = 'CERT-CONFLICT-01'"
        );
        assertFalse(conflicts.isEmpty());
        assertTrue(String.valueOf(conflicts.get(0).get("failure_reason")).contains("Field divergence"));
    }

    @Test
    @DisplayName("Email Suppression: Synthetic .invalid addresses are blocked by queueEmail, worker dispatch, and retryEmail")
    void testSyntheticEmailSuppression() {
        UUID orgId = createTestOrganization("Org Suppress Test", "org-suppress-" + UUID.randomUUID());
        UUID templateVersionId = createTestTemplateVersion(orgId);
        String placeholderEmail = "no-email-" + DigestUtils.sha256Hex("SAMPLE") + "@unspecified.legacy.invalid";

        UUID certId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date, status, custom_fields_json) " +
                        "VALUES (?, ?, ?, 'CERT-SUPPRESS-01', 'Test', ?, 'Course', '2026-01-01', 'ACTIVE', '{\"legacy_email_missing\":true}'::jsonb)",
                certId, orgId, templateVersionId, placeholderEmail
        );

        // 1. queueEmail must reject placeholder address
        assertThrows(IllegalArgumentException.class, () ->
                emailOutboxService.queueEmail(orgId, certId, placeholderEmail, "sender@test.com")
        );

        // 2. Direct outbox insertion to test worker suppression
        UUID outboxId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO email_outbox (id, organization_id, certificate_id, recipient_email, sender_identity, status, attempt_count, max_attempts, next_attempt_at, created_at) " +
                        "VALUES (?, ?, ?, ?, 'sender@test.com', 'PENDING', 0, 5, NOW(), NOW())",
                outboxId, orgId, certId, placeholderEmail
        );

        // Worker claims and processes single task
        long fenceToken = emailOutboxService.claimOutboxTask(outboxId, "test-worker");
        emailOutboxWorker.processSingleOutboxTask(outboxId);

        // Task must be marked FAILED with permanent suppression message
        Map<String, Object> outboxTask = adminJdbcTemplate.queryForMap(
                "SELECT status, error_message FROM email_outbox WHERE id = ?", outboxId
        );
        assertEquals("FAILED", outboxTask.get("status"));
        assertTrue(String.valueOf(outboxTask.get("error_message")).contains("Permanent suppression"));

        // 3. retryOutboxTask must reject placeholder address
        boolean retried = emailOutboxService.retryOutboxTask(orgId, outboxId);
        assertFalse(retried);
    }
}
