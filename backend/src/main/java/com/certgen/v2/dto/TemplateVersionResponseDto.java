package com.certgen.v2.dto;

import java.time.Instant;
import java.util.UUID;

public record TemplateVersionResponseDto(
        UUID id,
        UUID organizationId,
        UUID templateId,
        int versionNumber,
        String backgroundFileUrl,
        String backgroundType,
        int pageWidth,
        int pageHeight,
        String orientation,
        LayoutDefinitionDto layout,
        Instant createdAt
) {
}

