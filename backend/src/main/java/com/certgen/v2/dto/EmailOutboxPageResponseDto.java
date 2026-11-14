package com.certgen.v2.dto;

import java.util.List;

public record EmailOutboxPageResponseDto(
        List<EmailOutboxItemDto> items,
        int page,
        int size,
        long totalItems,
        int totalPages
) {}
