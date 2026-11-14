package com.certgen.v2.dto;

import java.time.Instant;
import java.util.UUID;

public record JobTaskResponseDto(
        UUID id,
        UUID batchJobId,
        int rowIndex,
        int priority,
        String status,
        String errorMessage,
        int retryCount,
        int maxRetries,
        long fenceToken,
        Instant completedAt,
        Instant createdAt
) {}
