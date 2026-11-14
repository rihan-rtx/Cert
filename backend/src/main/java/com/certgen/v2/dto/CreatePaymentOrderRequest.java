package com.certgen.v2.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;

public record CreatePaymentOrderRequest(
        @NotNull(message = "Package ID is required")
        UUID packageId
) {
}
