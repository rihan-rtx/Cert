package com.certgen.v2.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record WalletResponseDto(
        UUID id,
        UUID organizationId,
        BigDecimal availableBalance,
        BigDecimal reservedBalance,
        BigDecimal totalBalance,
        Instant updatedAt
) {
}
