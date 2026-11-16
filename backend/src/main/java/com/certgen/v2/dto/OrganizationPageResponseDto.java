package com.certgen.v2.dto;

import java.util.List;

public record OrganizationPageResponseDto(
        List<OrganizationSummaryDto> items,
        int page,
        int size,
        long totalItems,
        int totalPages
) {}
