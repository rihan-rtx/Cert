package com.certgen.v2.dto;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record AuditLogEntryDto(
        UUID id,
        UUID organizationId,
        UUID userId,
        String actorType,
        String action,
        String entityType,
        String entityId,
        Map<String, Object> details,
        String ipAddress,
        Instant createdAt
) {}
