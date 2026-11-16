package com.certgen.v2.dto;

import java.time.Instant;
import java.util.UUID;

public record OrganizationUserDto(
        UUID id,
        UUID organizationId,
        String email,
        String role,
        String status,
        Instant lastLoginAt,
        Instant createdAt
) {}
