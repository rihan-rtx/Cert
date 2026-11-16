package com.certgen.v2.migration;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Map;
import java.util.Optional;

@Service
public class MigrationCheckpointService {

    private static final Logger log = LoggerFactory.getLogger(MigrationCheckpointService.class);

    private final JdbcTemplate superAdminJdbcTemplate;
    private final ObjectMapper objectMapper;

    public record CheckpointRecord(
            String migrationName,
            int lastSourceId,
            int recordsProcessed,
            int recordsSkipped,
            String status
    ) {}

    public MigrationCheckpointService(
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate superAdminJdbcTemplate,
            ObjectMapper objectMapper) {
        this.superAdminJdbcTemplate = superAdminJdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public Optional<CheckpointRecord> getCheckpoint(String migrationName) {
        String sql = "SELECT migration_name, last_source_id, records_processed, records_skipped, status " +
                "FROM migration_checkpoints WHERE migration_name = ?";
        var list = superAdminJdbcTemplate.query(sql, (rs, rowNum) -> new CheckpointRecord(
                rs.getString("migration_name"),
                rs.getInt("last_source_id"),
                rs.getInt("records_processed"),
                rs.getInt("records_skipped"),
                rs.getString("status")
        ), migrationName);

        return list.isEmpty() ? Optional.empty() : Optional.of(list.get(0));
    }

    /**
     * Atomically advances the checkpoint within an existing active chunk transaction Connection.
     */
    public void advanceCheckpoint(
            Connection conn,
            String migrationName,
            int lastSourceId,
            int chunkProcessedCount,
            int chunkSkippedCount,
            String status,
            Map<String, Object> metadata) throws Exception {

        String metadataJson = (metadata != null && !metadata.isEmpty())
                ? objectMapper.writeValueAsString(metadata)
                : "{}";

        String upsertSql = "INSERT INTO migration_checkpoints " +
                "(migration_name, last_source_id, records_processed, records_skipped, status, metadata_json, updated_at) " +
                "VALUES (?, ?, ?, ?, ?, ?::jsonb, NOW()) " +
                "ON CONFLICT (migration_name) DO UPDATE SET " +
                "last_source_id = EXCLUDED.last_source_id, " +
                "records_processed = migration_checkpoints.records_processed + EXCLUDED.records_processed, " +
                "records_skipped = migration_checkpoints.records_skipped + EXCLUDED.records_skipped, " +
                "status = EXCLUDED.status, " +
                "metadata_json = EXCLUDED.metadata_json, " +
                "updated_at = NOW()";

        try (PreparedStatement ps = conn.prepareStatement(upsertSql)) {
            ps.setString(1, migrationName);
            ps.setInt(2, lastSourceId);
            ps.setInt(3, chunkProcessedCount);
            ps.setInt(4, chunkSkippedCount);
            ps.setString(5, status);
            ps.setString(6, metadataJson);
            ps.executeUpdate();
        }
    }
}
