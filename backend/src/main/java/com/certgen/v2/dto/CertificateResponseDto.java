package com.certgen.v2.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

public record CertificateResponseDto(
        UUID id,
        UUID organizationId,
        UUID templateVersionId,
        UUID batchJobId,
        String certificateId,
        String recipientName,
        String recipientEmail,
        String courseName,
        LocalDate issueDate,
        String status,
        String verificationUrl,
        Map<String, Object> customFields,
        Instant createdAt
) {
    public String getVerifyUrl() {
        return verificationUrl;
    }
}

