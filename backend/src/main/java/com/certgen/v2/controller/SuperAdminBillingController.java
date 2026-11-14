package com.certgen.v2.controller;

import com.certgen.v2.dto.CreditPackageDto;
import com.certgen.v2.dto.PaymentOrderResponseDto;
import com.certgen.v2.dto.PricingConfigDto;
import com.certgen.v2.service.CreditPackageService;
import com.certgen.v2.service.PricingService;
import com.certgen.v2.service.WalletService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/superadmin")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class SuperAdminBillingController {

    private final PricingService pricingService;
    private final CreditPackageService creditPackageService;
    private final WalletService walletService;
    private final JdbcTemplate superAdminJdbcTemplate;

    public SuperAdminBillingController(
            PricingService pricingService,
            CreditPackageService creditPackageService,
            WalletService walletService,
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate superAdminJdbcTemplate) {
        this.pricingService = pricingService;
        this.creditPackageService = creditPackageService;
        this.walletService = walletService;
        this.superAdminJdbcTemplate = superAdminJdbcTemplate;
    }

    // Pricing Management
    @GetMapping("/pricing")
    public ResponseEntity<List<PricingConfigDto>> listAllPricing() {
        return ResponseEntity.ok(pricingService.listAllPricing());
    }

    @PostMapping("/pricing/global")
    public ResponseEntity<Map<String, String>> upsertGlobalPricing(@RequestBody Map<String, Object> req) {
        String credentialType = (String) req.get("credentialType");
        BigDecimal cost = new BigDecimal(req.get("creditCost").toString());
        boolean active = req.get("isActive") == null || Boolean.parseBoolean(req.get("isActive").toString());

        pricingService.upsertGlobalPricing(credentialType, cost, active);
        return ResponseEntity.ok(Map.of("status", "SUCCESS"));
    }

    @PostMapping("/pricing/org")
    public ResponseEntity<Map<String, String>> upsertOrgOverride(@RequestBody Map<String, Object> req) {
        UUID organizationId = UUID.fromString((String) req.get("organizationId"));
        String credentialType = (String) req.get("credentialType");
        BigDecimal cost = new BigDecimal(req.get("creditCost").toString());
        boolean active = req.get("isActive") == null || Boolean.parseBoolean(req.get("isActive").toString());

        pricingService.upsertOrgOverride(organizationId, credentialType, cost, active);
        return ResponseEntity.ok(Map.of("status", "SUCCESS"));
    }

    // Credit Packages Management
    @GetMapping("/credit-packages")
    public ResponseEntity<List<CreditPackageDto>> listAllPackages() {
        return ResponseEntity.ok(creditPackageService.listAllPackages());
    }

    @PostMapping("/credit-packages")
    public ResponseEntity<CreditPackageDto> createPackage(@RequestBody Map<String, Object> req) {
        String name = (String) req.get("name");
        BigDecimal credits = new BigDecimal(req.get("credits").toString());
        BigDecimal priceInr = new BigDecimal(req.get("priceInr").toString());
        boolean active = req.get("isActive") == null || Boolean.parseBoolean(req.get("isActive").toString());

        return ResponseEntity.ok(creditPackageService.createPackage(name, credits, priceInr, active));
    }

    @PutMapping("/credit-packages/{id}")
    public ResponseEntity<CreditPackageDto> updatePackage(
            @PathVariable UUID id,
            @RequestBody Map<String, Object> req
    ) {
        String name = (String) req.get("name");
        BigDecimal credits = new BigDecimal(req.get("credits").toString());
        BigDecimal priceInr = new BigDecimal(req.get("priceInr").toString());
        boolean active = req.get("isActive") == null || Boolean.parseBoolean(req.get("isActive").toString());

        return ResponseEntity.ok(creditPackageService.updatePackage(id, name, credits, priceInr, active));
    }

    // Manual Wallet Credit Adjustment (Bonus / Corrections)
    @PostMapping("/wallets/adjust")
    public ResponseEntity<Map<String, Object>> adjustWalletBalance(@RequestBody Map<String, Object> req) {
        UUID organizationId = UUID.fromString((String) req.get("organizationId"));
        BigDecimal credits = new BigDecimal(req.get("credits").toString());
        String reason = req.getOrDefault("reason", "SUPERADMIN_ADJUSTMENT").toString();
        String idempotencyKey = "ADJUST:" + UUID.randomUUID();

        walletService.topUpCredits(organizationId, credits, "MANUAL_ADJUSTMENT", reason, idempotencyKey);
        return ResponseEntity.ok(Map.of("status", "SUCCESS", "adjustedCredits", credits));
    }

    // Global Payments Overview
    @GetMapping("/payments")
    public ResponseEntity<List<PaymentOrderResponseDto>> listPlatformPayments(
            @RequestParam(defaultValue = "100") int limit,
            @RequestParam(defaultValue = "0") int offset
    ) {
        String sql = "SELECT po.id, po.organization_id, po.credit_package_id, cp.name AS package_name, " +
                "po.razorpay_order_id, po.razorpay_payment_id, po.amount_inr, po.credits_awarded, po.status, po.created_at " +
                "FROM payment_orders po " +
                "JOIN credit_packages cp ON cp.id = po.credit_package_id " +
                "ORDER BY po.created_at DESC LIMIT ? OFFSET ?";

        List<PaymentOrderResponseDto> payments = superAdminJdbcTemplate.query(sql, (rs, rowNum) -> new PaymentOrderResponseDto(
                rs.getObject("id", UUID.class),
                rs.getObject("organization_id", UUID.class),
                rs.getObject("credit_package_id", UUID.class),
                rs.getString("package_name"),
                rs.getString("razorpay_order_id"),
                rs.getString("razorpay_payment_id"),
                rs.getBigDecimal("amount_inr"),
                rs.getBigDecimal("credits_awarded"),
                rs.getString("status"),
                rs.getTimestamp("created_at").toInstant()
        ), limit, offset);

        return ResponseEntity.ok(payments);
    }
}
