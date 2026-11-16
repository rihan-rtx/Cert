package com.certgen.v2.service;

import com.certgen.v2.dto.AuditLogEntryDto;
import com.certgen.v2.dto.AuditLogPageResponseDto;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Service
public class AuditLogService {

    private static final Logger log = LoggerFactory.getLogger(AuditLogService.class);

    private final JdbcTemplate superAdminJdbcTemplate;
    private final ObjectMapper objectMapper;

    public AuditLogService(
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate superAdminJdbcTemplate,
            ObjectMapper objectMapper) {
        this.superAdminJdbcTemplate = superAdminJdbcTemplate;
        this.objectMapper = objectMapper;
    }

    public void recordEvent(
            UUID organizationId,
            UUID userId,
            String actorType,
            String action,
            String entityType,
            String entityId,
            Map<String, Object> details,
            String ipAddress) {

        try {
            UUID auditId = UUID.randomUUID();
            String detailsJson = (details != null && !details.isEmpty())
                    ? objectMapper.writeValueAsString(details)
                    : "{}";

            String sql = "INSERT INTO audit_logs " +
                    "(id, organization_id, user_id, actor_type, action, entity_type, entity_id, details_json, ip_address, created_at) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, NOW())";

            superAdminJdbcTemplate.update(
                    sql,
                    auditId,
                    organizationId,
                    userId,
                    actorType != null ? actorType : "SYSTEM",
                    action,
                    entityType,
                    entityId,
                    detailsJson,
                    ipAddress
            );
        } catch (Exception ex) {
            log.error("Failed to persist audit log entry for action {}: {}", action, ex.getMessage(), ex);
        }
    }

    public AuditLogPageResponseDto queryPlatformAuditLogs(
            int page,
            int size,
            UUID organizationId,
            String action,
            String actorType) {

        int validPage = Math.max(0, page);
        int validSize = Math.min(100, Math.max(1, size));
        int offset = validPage * validSize;

        StringBuilder whereClause = new StringBuilder(" WHERE 1=1 ");
        List<Object> params = new ArrayList<>();

        if (organizationId != null) {
            whereClause.append(" AND organization_id = ? ");
            params.add(organizationId);
        }
        if (action != null && !action.isBlank()) {
            whereClause.append(" AND action = ? ");
            params.add(action.trim());
        }
        if (actorType != null && !actorType.isBlank()) {
            whereClause.append(" AND actor_type = ? ");
            params.add(actorType.trim());
        }

        String countSql = "SELECT COUNT(*) FROM audit_logs " + whereClause;
        Long totalCount = superAdminJdbcTemplate.queryForObject(countSql, Long.class, params.toArray());
        long totalItems = totalCount != null ? totalCount : 0L;
        int totalPages = (int) Math.ceil((double) totalItems / validSize);

        String selectSql = "SELECT id, organization_id, user_id, actor_type, action, entity_type, entity_id, " +
                "details_json, ip_address, created_at FROM audit_logs " +
                whereClause +
                " ORDER BY created_at DESC LIMIT ? OFFSET ?";

        List<Object> queryParams = new ArrayList<>(params);
        queryParams.add(validSize);
        queryParams.add(offset);

        List<AuditLogEntryDto> entries = superAdminJdbcTemplate.query(selectSql, (rs, rowNum) -> {
            UUID id = (UUID) rs.getObject("id");
            UUID orgId = (UUID) rs.getObject("organization_id");
            UUID usrId = (UUID) rs.getObject("user_id");
            String actType = rs.getString("actor_type");
            String act = rs.getString("action");
            String entType = rs.getString("entity_type");
            String entId = rs.getString("entity_id");
            String detailsStr = rs.getString("details_json");
            String ip = rs.getString("ip_address");
            Timestamp createdAtTs = rs.getTimestamp("created_at");
            Instant createdAt = createdAtTs != null ? createdAtTs.toInstant() : Instant.now();

            Map<String, Object> detailsMap = Map.of();
            if (detailsStr != null && !detailsStr.isBlank()) {
                try {
                    detailsMap = objectMapper.readValue(detailsStr, Map.class);
                } catch (Exception ignored) {}
            }

            return new AuditLogEntryDto(id, orgId, usrId, actType, act, entType, entId, detailsMap, ip, createdAt);
        }, queryParams.toArray());

        return new AuditLogPageResponseDto(entries, validPage, validSize, totalItems, totalPages);
    }
}
