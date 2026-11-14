package com.certgen.v2.dto;

import java.time.Instant;
import java.util.UUID;

public record BatchJobResponseDto(
        UUID id,
        UUID organizationId,
        UUID templateVersionId,
        String status,
        int totalRecords,
        int processedRecords,
        int successfulRecords,
        int failedRecords,
        String zipFileUrl,
        Instant zipExpiresAt,
        Instant createdAt
) {
}

