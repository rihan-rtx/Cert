package com.certgen.v2.dto;

import java.time.LocalDate;

public record CertificateVerificationResponseDto(
        boolean valid,
        String certificateId,
        String recipientName,
        String courseName,
        LocalDate issueDate,
        String organizationName,
        String status,
        String revocationReason
) {
}

