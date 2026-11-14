package com.certgen.v2.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record CreditPackageDto(
        UUID id,
        String name,
        BigDecimal credits,
        BigDecimal priceInr,
        boolean isActive,
        Instant createdAt
) {
}
