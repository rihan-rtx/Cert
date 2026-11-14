package com.certgen.v2.controller;

import com.certgen.v2.dto.*;
import com.certgen.v2.security.TenantContextHolder;
import com.certgen.v2.service.RazorpayPaymentService;
import com.certgen.v2.service.WalletService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/wallets")
public class WalletController {

    private final WalletService walletService;
    private final RazorpayPaymentService razorpayPaymentService;

    public WalletController(WalletService walletService, RazorpayPaymentService razorpayPaymentService) {
        this.walletService = walletService;
        this.razorpayPaymentService = razorpayPaymentService;
    }

    @GetMapping("/me")
    public ResponseEntity<WalletResponseDto> getMyWallet() {
        UUID organizationId = TenantContextHolder.getTenantId();
        if (organizationId == null) {
            return ResponseEntity.status(403).build();
        }
        return ResponseEntity.ok(walletService.getOrCreateWallet(organizationId));
    }

    @GetMapping("/transactions")
    public ResponseEntity<List<WalletTransactionDto>> getTransactionHistory(
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset
    ) {
        UUID organizationId = TenantContextHolder.getTenantId();
        if (organizationId == null) {
            return ResponseEntity.status(403).build();
        }
        return ResponseEntity.ok(walletService.getTransactionHistory(organizationId, limit, offset));
    }

    @GetMapping("/key")
    public ResponseEntity<Map<String, String>> getRazorpayKey() {
        return ResponseEntity.ok(Map.of("keyId", razorpayPaymentService.getKeyId()));
    }

    @PostMapping("/orders")
    public ResponseEntity<PaymentOrderResponseDto> createPaymentOrder(
            @Valid @RequestBody CreatePaymentOrderRequest request
    ) {
        UUID organizationId = TenantContextHolder.getTenantId();
        if (organizationId == null) {
            return ResponseEntity.status(403).build();
        }
        return ResponseEntity.ok(razorpayPaymentService.createPaymentOrder(organizationId, request.packageId()));
    }

    @PostMapping("/orders/verify")
    public ResponseEntity<Map<String, Object>> verifyPaymentSignature(
            @Valid @RequestBody VerifyPaymentRequest request
    ) {
        boolean valid = razorpayPaymentService.verifyPaymentSignature(
                request.razorpayOrderId(),
                request.razorpayPaymentId(),
                request.razorpaySignature()
        );

        return ResponseEntity.ok(Map.of(
                "verified", valid,
                "orderId", request.razorpayOrderId(),
                "paymentId", request.razorpayPaymentId()
        ));
    }

    @GetMapping("/orders")
    public ResponseEntity<List<PaymentOrderResponseDto>> getPaymentOrders(
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset
    ) {
        UUID organizationId = TenantContextHolder.getTenantId();
        if (organizationId == null) {
            return ResponseEntity.status(403).build();
        }
        return ResponseEntity.ok(razorpayPaymentService.listPaymentOrders(organizationId, limit, offset));
    }
}
