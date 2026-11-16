package com.certgen.v2.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record OrganizationSummaryDto(
        UUID id,
        String name,
        String slug,
        String status,
        Instant createdAt,
        long userCount,
        long certificateCount,
        BigDecimal walletBalance
) {}
