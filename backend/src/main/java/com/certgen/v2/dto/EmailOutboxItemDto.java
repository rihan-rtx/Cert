package com.certgen.v2.dto;

import java.time.Instant;
import java.util.UUID;

public record EmailOutboxItemDto(
        UUID id,
        UUID organizationId,
        UUID certificateId,
        String certificateCode,
        String recipientName,
        String recipientEmail,
        String senderIdentity,
        String status,
        String providerMessageId,
        int attemptCount,
        int maxAttempts,
        String errorMessage,
        Instant sentAt,
        Instant nextAttemptAt,
        Instant createdAt
) {}
