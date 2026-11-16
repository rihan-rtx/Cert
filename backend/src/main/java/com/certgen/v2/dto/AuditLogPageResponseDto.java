package com.certgen.v2.dto;

import java.util.List;

public record AuditLogPageResponseDto(
        List<AuditLogEntryDto> items,
        int page,
        int size,
        long totalItems,
        int totalPages
) {}
