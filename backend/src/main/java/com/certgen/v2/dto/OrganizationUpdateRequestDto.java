package com.certgen.v2.dto;

import java.util.Map;

public record OrganizationUpdateRequestDto(
        String name,
        Map<String, Object> settings
) {}
