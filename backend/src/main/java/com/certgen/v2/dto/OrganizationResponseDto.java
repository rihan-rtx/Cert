package com.certgen.v2.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record OrganizationResponseDto(
        UUID id,
        String name,
        String slug,
        String status,
        Map<String, Object> settings,
        Instant createdAt,
        BigDecimal walletBalance,
        BigDecimal reservedBalance,
        long userCount,
        long certificateCount,
        long templateCount,
        long batchJobCount
) {}
