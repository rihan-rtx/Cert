package com.certgen.v2.dto;

import java.time.Instant;
import java.util.UUID;

public record TemplateResponseDto(
        UUID id,
        UUID organizationId,
        String name,
        UUID currentVersionId,
        boolean isArchived,
        Instant createdAt,
        TemplateVersionResponseDto currentVersion
) {
}

