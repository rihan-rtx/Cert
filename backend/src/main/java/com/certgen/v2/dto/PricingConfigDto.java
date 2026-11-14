package com.certgen.v2.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PricingConfigDto(
        UUID id,
        UUID organizationId,
        String credentialType,
        BigDecimal creditCost,
        boolean isActive,
        Instant updatedAt
) {
}
