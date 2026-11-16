package com.certgen.v2.dto;

import java.math.BigDecimal;

public record PlatformOverviewDto(
        long totalOrganizations,
        long activeOrganizations,
        long suspendedOrganizations,
        long archivedOrganizations,
        long totalUsers,
        long totalCertificatesIssued,
        long totalBatchesProcessed,
        BigDecimal totalPlatformCreditsAvailable,
        BigDecimal totalPlatformRevenueInr
) {}
