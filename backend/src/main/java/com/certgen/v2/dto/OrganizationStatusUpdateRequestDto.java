package com.certgen.v2.dto;

import jakarta.validation.constraints.NotBlank;

public record OrganizationStatusUpdateRequestDto(
        @NotBlank(message = "Status is required")
        String status,
        String reason
) {}
