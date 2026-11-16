package com.certgen.v2.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;
import java.util.Map;

public record OrganizationCreateRequestDto(
        @NotBlank(message = "Organization name is required")
        String name,

        @NotBlank(message = "Organization slug is required")
        @Pattern(regexp = "^[a-z0-9-]+$", message = "Slug must contain only lowercase alphanumeric characters and hyphens")
        String slug,

        @NotBlank(message = "Admin email is required")
        @Email(message = "Valid admin email is required")
        String adminEmail,

        String adminPassword,
        BigDecimal initialCredits,
        Map<String, Object> settings
) {}
