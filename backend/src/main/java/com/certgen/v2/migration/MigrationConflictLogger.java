package com.certgen.v2.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class MigrationConflictLogger {

    private static final Logger log = LoggerFactory.getLogger(MigrationConflictLogger.class);

    private final DataSource superAdminDataSource;
    private final ObjectMapper objectMapper;

    public MigrationConflictLogger(
            @Qualifier("superAdminDataSource") DataSource superAdminDataSource,
            ObjectMapper objectMapper) {
        this.superAdminDataSource = superAdminDataSource;
        this.objectMapper = objectMapper;
    }

    /**
     * Durably logs a migration conflict record to internal_security.migration_conflicts using
     * an isolated connection with immediate autocommit so the entry survives rollback of
     * the caller's main migration transaction.
     */
    public UUID logConflict(
            String certificateId,
            int sourcePk,
            List<String> differingFields,
            Map<String, Object> sourcePayload,
            Map<String, Object> targetPayload,
            String failureReason) {

        UUID conflictId = UUID.randomUUID();

        String sql = "INSERT INTO internal_security.migration_conflicts " +
                "(conflict_id, certificate_id, source_pk, conflict_timestamp, differing_fields, source_payload, target_payload, failure_reason) " +
                "VALUES (?, ?, ?, NOW(), ?, ?::jsonb, ?::jsonb, ?)";

        try (Connection conn = superAdminDataSource.getConnection()) {
            boolean originalAutoCommit = conn.getAutoCommit();
            try {
                conn.setAutoCommit(true);
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    String[] fieldsArray = (differingFields != null && !differingFields.isEmpty())
                            ? differingFields.toArray(new String[0])
                            : new String[]{"ALL"};
                    Array sqlArray = conn.createArrayOf("text", fieldsArray);

                    String sourceJson = sourcePayload != null ? objectMapper.writeValueAsString(sourcePayload) : "{}";
                    String targetJson = targetPayload != null ? objectMapper.writeValueAsString(targetPayload) : "{}";

                    ps.setObject(1, conflictId);
                    ps.setString(2, certificateId != null ? certificateId : "UNKNOWN");
                    ps.setInt(3, sourcePk);
                    ps.setArray(4, sqlArray);
                    ps.setString(5, sourceJson);
                    ps.setString(6, targetJson);
                    ps.setString(7, failureReason != null ? failureReason : "Unspecified migration conflict");

                    ps.executeUpdate();
                    log.error("Durably logged migration conflict {} for certId '{}' (sourcePk: {}): {}",
                            conflictId, certificateId, sourcePk, failureReason);
                }
            } finally {
                conn.setAutoCommit(originalAutoCommit);
            }
        } catch (Exception ex) {
            log.error("CRITICAL: Failed to durably log migration conflict for certId '{}': {}",
                    certificateId, ex.getMessage(), ex);
            throw new RuntimeException("Failed to persist durable migration conflict: " + ex.getMessage(), ex);
        }

        return conflictId;
    }
}
