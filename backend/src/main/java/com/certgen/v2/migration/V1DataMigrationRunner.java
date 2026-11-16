package com.certgen.v2.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.nio.CharBuffer;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class V1DataMigrationRunner {

    private static final Logger log = LoggerFactory.getLogger(V1DataMigrationRunner.class);

    private final DataSource superAdminDataSource;
    private final JdbcTemplate superAdminJdbcTemplate;
    private final LegacyTemplateDiscoveryService templateDiscoveryService;
    private final V1CertificateTransformer certificateTransformer;
    private final MigrationCheckpointService checkpointService;
    private final MigrationConflictLogger conflictLogger;
    private final MigrationProperties properties;
    private final ObjectMapper objectMapper;

    public record MigrationResult(
            int totalSourceProcessed,
            int migratedNew,
            int skippedIdentical,
            int conflicts,
            int rejected,
            int migratedStandard,
            int migratedSanitizedEmail,
            int migratedOrphanTemplate,
            int migratedSanitizedAndOrphan,
            int lastSourceId,
            boolean success
    ) {}

    public V1DataMigrationRunner(
            @Qualifier("superAdminDataSource") DataSource superAdminDataSource,
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate superAdminJdbcTemplate,
            LegacyTemplateDiscoveryService templateDiscoveryService,
            V1CertificateTransformer certificateTransformer,
            MigrationCheckpointService checkpointService,
            MigrationConflictLogger conflictLogger,
            MigrationProperties properties,
            ObjectMapper objectMapper) {
        this.superAdminDataSource = superAdminDataSource;
        this.superAdminJdbcTemplate = superAdminJdbcTemplate;
        this.templateDiscoveryService = templateDiscoveryService;
        this.certificateTransformer = certificateTransformer;
        this.checkpointService = checkpointService;
        this.conflictLogger = conflictLogger;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    /**
     * Executes the Milestone 6.1 Legacy Migration:
     * 1. Bootstraps the Legacy Organization in v2.
     * 2. Migrates the legacy admin user to ORG_ADMIN with BCrypt 12 and in-memory zeroization.
     * 3. Executes Stage 1 dynamic template discovery and asset verification.
     * 4. Executes Stage 2 chunked keyset certificate streaming with atomic checkpointing and conflict logging.
     */
    public MigrationResult runMigration(Connection legacyConn) throws Exception {
        log.info("Starting V1 Data Migration Engine (Milestone 6.1)...");

        // 1. Ensure Legacy Organization exists
        UUID legacyOrgId = ensureLegacyOrganization();

        // 2. Migrate legacy administrator if admin table exists and email is configured
        migrateLegacyAdmin(legacyConn, legacyOrgId);

        // 3. Stage 1: Template Discovery & Asset Verification
        var templateMapping = templateDiscoveryService.discoverAndRegisterTemplates(legacyConn, legacyOrgId);

        // 4. Stage 2: Keyset streaming chunked certificate import
        String migrationName = "v1_certificates";
        int lastSourceId = checkpointService.getCheckpoint(migrationName)
                .map(MigrationCheckpointService.CheckpointRecord::lastSourceId)
                .orElse(0);

        int chunkSize = Math.max(1, properties.getChunkSize());
        log.info("Resuming certificate migration from source ID > {} with chunk size {}", lastSourceId, chunkSize);

        int totalProcessed = 0;
        int totalMigratedNew = 0;
        int totalSkippedIdentical = 0;
        int totalConflicts = 0;
        int totalRejected = 0;
        int countStandard = 0;
        int countSanitizedEmail = 0;
        int countOrphanTemplate = 0;
        int countBoth = 0;

        String selectQuery = "SELECT id, name, course, date, certificate_id, email, template_id " +
                "FROM certificates WHERE id > ? ORDER BY id ASC LIMIT ?";

        boolean hasMore = true;
        while (hasMore) {
            List<Map<String, Object>> chunkRows = new ArrayList<>();
            try (PreparedStatement ps = legacyConn.prepareStatement(selectQuery)) {
                ps.setInt(1, lastSourceId);
                ps.setInt(2, chunkSize);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Map<String, Object> row = new HashMap<>();
                        row.put("id", rs.getInt("id"));
                        row.put("name", rs.getString("name"));
                        row.put("course", rs.getString("course"));
                        row.put("date", rs.getDate("date"));
                        row.put("certificate_id", rs.getString("certificate_id"));
                        row.put("email", rs.getString("email"));
                        row.put("template_id", rs.getObject("template_id", Integer.class));
                        chunkRows.add(row);
                    }
                }
            }

            if (chunkRows.isEmpty()) {
                hasMore = false;
                break;
            }

            int chunkLastId = lastSourceId;
            int chunkInserted = 0;
            int chunkSkipped = 0;

            // Execute chunk import within an atomic PostgreSQL transaction
            try (Connection targetConn = superAdminDataSource.getConnection()) {
                targetConn.setAutoCommit(false);
                try {
                    String insertSql = "INSERT INTO certificates " +
                            "(id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date, status, custom_fields_json, created_at) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE', ?::jsonb, NOW())";

                    try (PreparedStatement insertPs = targetConn.prepareStatement(insertSql)) {
                        for (Map<String, Object> row : chunkRows) {
                            int srcId = (int) row.get("id");
                            chunkLastId = Math.max(chunkLastId, srcId);
                            totalProcessed++;

                            String certId = (String) row.get("certificate_id");
                            String name = (String) row.get("name");
                            String course = (String) row.get("course");
                            Date date = (Date) row.get("date");
                            String email = (String) row.get("email");
                            Integer templateId = (Integer) row.get("template_id");

                            // Structural validation check
                            if (certId == null || certId.isBlank() || name == null || name.isBlank() ||
                                    course == null || course.isBlank() || date == null) {
                                totalRejected++;
                                conflictLogger.logConflict(
                                        certId != null ? certId : "UNKNOWN",
                                        srcId,
                                        List.of("structural_validation"),
                                        row,
                                        Map.of(),
                                        "Source certificate record is structurally invalid (missing mandatory fields)"
                                );
                                throw new IllegalStateException("Structural rejection on source id " + srcId);
                            }

                            // Transform legacy record
                            var transformed = certificateTransformer.transform(
                                    srcId,
                                    certId,
                                    name,
                                    course,
                                    date,
                                    email,
                                    templateId,
                                    legacyOrgId,
                                    templateMapping.defaultTemplateVersionId(),
                                    templateMapping.nullFallbackTemplateVersionId(),
                                    templateMapping.legacyIdToVersionMap()
                            );

                            // Existing target record check
                            Optional<TargetRecord> existingTarget = findExistingTargetCertificate(targetConn, certId);
                            if (existingTarget.isPresent()) {
                                TargetRecord tr = existingTarget.get();
                                boolean matches = matchesTransformed(transformed, tr);
                                if (matches) {
                                    chunkSkipped++;
                                    totalSkippedIdentical++;
                                    continue;
                                } else {
                                    totalConflicts++;
                                    String failureReason = "Field divergence on existing certificate " + certId;
                                    conflictLogger.logConflict(
                                            certId,
                                            srcId,
                                            List.of("canonical_equality"),
                                            row,
                                            tr.toMap(),
                                            failureReason
                                    );
                                    throw new IllegalStateException("CRITICAL CONFLICT: " + failureReason);
                                }
                            }

                            // Pre-check synthetic email collision in database
                            if (transformed.legacyEmailMissing()) {
                                checkSyntheticEmailCollision(targetConn, transformed.recipientEmail(), certId);
                            }

                            // Insert new certificate
                            insertPs.setObject(1, UUID.randomUUID());
                            insertPs.setObject(2, transformed.organizationId());
                            insertPs.setObject(3, transformed.templateVersionId());
                            insertPs.setString(4, transformed.certificateId());
                            insertPs.setString(5, transformed.recipientName());
                            insertPs.setString(6, transformed.recipientEmail());
                            insertPs.setString(7, transformed.courseName());
                            insertPs.setDate(8, Date.valueOf(transformed.issueDate()));
                            insertPs.setString(9, transformed.customFieldsJson());
                            insertPs.executeUpdate();

                            chunkInserted++;
                            totalMigratedNew++;

                            switch (transformed.subcategory()) {
                                case MIGRATED_STANDARD -> countStandard++;
                                case MIGRATED_SANITIZED_EMAIL -> countSanitizedEmail++;
                                case MIGRATED_ORPHAN_TEMPLATE -> countOrphanTemplate++;
                                case MIGRATED_SANITIZED_AND_ORPHAN -> countBoth++;
                            }
                        }
                    }

                    // Atomically advance checkpoint with the chunk inserts
                    checkpointService.advanceCheckpoint(
                            targetConn,
                            migrationName,
                            chunkLastId,
                            chunkInserted,
                            chunkSkipped,
                            "IN_PROGRESS",
                            Map.of("last_processed_chunk_size", chunkRows.size())
                    );

                    targetConn.commit();
                    lastSourceId = chunkLastId;

                    log.info("Committed migration chunk: Last Source ID {}, Newly Inserted {}, Skipped Identical {}",
                            lastSourceId, chunkInserted, chunkSkipped);

                } catch (Exception ex) {
                    targetConn.rollback();
                    log.error("Rolled back migration chunk ending at source ID {}: {}", chunkLastId, ex.getMessage());
                    throw ex;
                }
            }
        }

        // Finalize checkpoint status
        try (Connection targetConn = superAdminDataSource.getConnection()) {
            checkpointService.advanceCheckpoint(
                    targetConn,
                    migrationName,
                    lastSourceId,
                    0,
                    0,
                    "COMPLETED",
                    Map.of("total_migrated", totalMigratedNew, "total_skipped", totalSkippedIdentical)
            );
        }

        log.info("Migration Run Completed Successfully! Total: {}, Migrated: {}, Skipped: {}, Conflicts: {}, Rejected: {}",
                totalProcessed, totalMigratedNew, totalSkippedIdentical, totalConflicts, totalRejected);

        return new MigrationResult(
                totalProcessed,
                totalMigratedNew,
                totalSkippedIdentical,
                totalConflicts,
                totalRejected,
                countStandard,
                countSanitizedEmail,
                countOrphanTemplate,
                countBoth,
                lastSourceId,
                totalConflicts == 0 && totalRejected == 0
        );
    }

    private UUID ensureLegacyOrganization() {
        String slug = properties.getLegacyOrgSlug();
        List<Map<String, Object>> existing = superAdminJdbcTemplate.queryForList(
                "SELECT id FROM organizations WHERE slug = ?", slug
        );

        if (!existing.isEmpty()) {
            return (UUID) existing.get(0).get("id");
        }

        UUID orgId = UUID.randomUUID();
        superAdminJdbcTemplate.update(
                "INSERT INTO organizations (id, name, slug, status, settings_json) VALUES (?, ?, ?, 'ACTIVE', '{}'::jsonb)",
                orgId, properties.getLegacyOrgName(), slug
        );

        // Ensure credit wallet exists for legacy organization
        superAdminJdbcTemplate.update(
                "INSERT INTO wallets (id, organization_id, available_balance, reserved_balance) VALUES (?, ?, 100000.00, 0.00) " +
                        "ON CONFLICT (organization_id) DO NOTHING",
                UUID.randomUUID(), orgId
        );

        log.info("Initialized Legacy Organization '{}' (slug: {}, id: {})",
                properties.getLegacyOrgName(), slug, orgId);

        return orgId;
    }

    private void migrateLegacyAdmin(Connection legacyConn, UUID organizationId) {
        String adminEmail = properties.getLegacyAdminEmail();
        if (adminEmail == null || adminEmail.isBlank()) {
            log.warn("No --legacy-admin-email specified; skipping legacy administrator account provisioning.");
            return;
        }

        String normalizedEmail = adminEmail.trim().toLowerCase();

        List<Map<String, Object>> existingUser = superAdminJdbcTemplate.queryForList(
                "SELECT id FROM users WHERE email = ?", normalizedEmail
        );
        if (!existingUser.isEmpty()) {
            log.info("Legacy administrator user with email '{}' already exists in v2.", normalizedEmail);
            return;
        }

        // Query legacy admin table
        String query = "SELECT username FROM admin LIMIT 1";
        String legacyUsername = "admin";
        try (Statement stmt = legacyConn.createStatement();
             ResultSet rs = stmt.executeQuery(query)) {
            if (rs.next()) {
                legacyUsername = rs.getString("username");
            }
        } catch (Exception ex) {
            log.warn("Could not query legacy admin table (may not exist in test fixture): {}", ex.getMessage());
        }

        // Generate cryptographically random secret in memory, hash with BCrypt 12, zeroize secret buffer
        char[] secretChars = new char[32];
        SecureRandom sr = new SecureRandom();
        String alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789!@#$%^&*";
        for (int i = 0; i < secretChars.length; i++) {
            secretChars[i] = alphabet.charAt(sr.nextInt(alphabet.length()));
        }

        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(12);
        String bcryptHash = encoder.encode(CharBuffer.wrap(secretChars));
        Arrays.fill(secretChars, '\0'); // Strict in-memory zeroization

        UUID userId = UUID.randomUUID();
        superAdminJdbcTemplate.update(
                "INSERT INTO users (id, organization_id, email, password_hash, role, status, created_at) " +
                        "VALUES (?, ?, ?, ?, 'ORG_ADMIN', 'ACTIVE', NOW())",
                userId, organizationId, normalizedEmail, bcryptHash
        );
        log.info("Migrated legacy admin user '{}' to v2 ORG_ADMIN with email '{}' (requires out-of-band password reset)",
                legacyUsername, normalizedEmail);
    }

    private record TargetRecord(
            UUID id,
            UUID organizationId,
            UUID templateVersionId,
            String certificateId,
            String recipientName,
            String recipientEmail,
            String courseName,
            LocalDate issueDate,
            String status,
            String customFieldsJson
    ) {
        public Map<String, Object> toMap() {
            return Map.of(
                    "certificate_id", certificateId != null ? certificateId : "",
                    "recipient_name", recipientName != null ? recipientName : "",
                    "recipient_email", recipientEmail != null ? recipientEmail : "",
                    "course_name", courseName != null ? courseName : "",
                    "issue_date", issueDate != null ? issueDate.toString() : "",
                    "template_version_id", templateVersionId != null ? templateVersionId.toString() : "",
                    "status", status != null ? status : "",
                    "custom_fields", customFieldsJson != null ? customFieldsJson : ""
            );
        }
    }

    private Optional<TargetRecord> findExistingTargetCertificate(Connection conn, String certId) throws SQLException {
        String sql = "SELECT id, organization_id, template_version_id, certificate_id, recipient_name, " +
                "recipient_email, course_name, issue_date, status, custom_fields_json " +
                "FROM certificates WHERE certificate_id = ?";

        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, certId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(new TargetRecord(
                            (UUID) rs.getObject("id"),
                            (UUID) rs.getObject("organization_id"),
                            (UUID) rs.getObject("template_version_id"),
                            rs.getString("certificate_id"),
                            rs.getString("recipient_name"),
                            rs.getString("recipient_email"),
                            rs.getString("course_name"),
                            rs.getDate("issue_date").toLocalDate(),
                            rs.getString("status"),
                            rs.getString("custom_fields_json")
                    ));
                }
            }
        }
        return Optional.empty();
    }

    private boolean matchesTransformed(V1CertificateTransformer.TransformedCertificate src, TargetRecord tr) {
        if (!src.certificateId().equals(tr.certificateId())) return false;
        if (!src.recipientName().equals(tr.recipientName())) return false;
        if (!src.recipientEmail().equalsIgnoreCase(tr.recipientEmail())) return false;
        if (!src.courseName().equals(tr.courseName())) return false;
        if (!src.issueDate().equals(tr.issueDate())) return false;
        if (!src.templateVersionId().equals(tr.templateVersionId())) return false;
        if (!src.organizationId().equals(tr.organizationId())) return false;
        return true;
    }

    private void checkSyntheticEmailCollision(Connection conn, String syntheticEmail, String currentCertId) throws SQLException {
        String sql = "SELECT certificate_id FROM certificates WHERE recipient_email = ? AND certificate_id != ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, syntheticEmail);
            ps.setString(2, currentCertId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String collidingCertId = rs.getString("certificate_id");
                    String msg = "Synthetic email collision detected between cert '" + currentCertId + "' and existing cert '" + collidingCertId + "' on address: " + syntheticEmail;
                    conflictLogger.logConflict(
                            currentCertId,
                            0,
                            List.of("recipient_email"),
                            Map.of("synthetic_email", syntheticEmail, "cert_id", currentCertId),
                            Map.of("colliding_cert_id", collidingCertId),
                            msg
                    );
                    throw new IllegalStateException("CRITICAL: " + msg);
                }
            }
        }
    }
}
