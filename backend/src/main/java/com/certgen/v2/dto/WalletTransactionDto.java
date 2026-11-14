package com.certgen.v2.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record WalletTransactionDto(
        UUID id,
        UUID organizationId,
        UUID walletId,
        String idempotencyKey,
        BigDecimal amount,
        String type,
        String referenceType,
        String referenceId,
        BigDecimal balanceAfter,
        Instant createdAt
) {
}
