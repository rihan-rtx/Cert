package com.certgen.v2.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record PaymentOrderResponseDto(
        UUID id,
        UUID organizationId,
        UUID creditPackageId,
        String packageName,
        String razorpayOrderId,
        String razorpayPaymentId,
        BigDecimal amountInr,
        BigDecimal creditsAwarded,
        String status,
        Instant createdAt
) {
}
