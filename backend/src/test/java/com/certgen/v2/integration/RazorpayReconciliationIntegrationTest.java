package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.service.PaymentWebhookService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Test Suite 4: Razorpay Webhook Idempotency & Captured Status Check")
public class RazorpayReconciliationIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private PaymentWebhookService webhookService;

    @Test
    @DisplayName("Should reject uncaptured webhooks and guarantee idempotent top-up on duplicate captured events")
    void testRazorpayWebhookProcessing() {
        UUID orgId = createTestOrganization("Payment Org", "payment-org-" + UUID.randomUUID());
        initializeWallet(orgId, BigDecimal.ZERO, BigDecimal.ZERO);

        UUID packageId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO credit_packages (id, name, credits, price_inr, is_active) VALUES (?, 'Growth Pack', 500.00, 2500.00, true)",
                packageId
        );

        String rzpOrderId = "order_test_" + System.currentTimeMillis();
        UUID orderId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO payment_orders (id, organization_id, credit_package_id, razorpay_order_id, amount_inr, credits_awarded, status) " +
                        "VALUES (?, ?, ?, ?, 2500.00, 500.00, 'PENDING')",
                orderId, orgId, packageId, rzpOrderId
        );

        String webhookId1 = "wh_evt_tampered_" + System.currentTimeMillis();
        String rzpPaymentId = "pay_rzp_" + System.currentTimeMillis();

        // 1. Attempt tampered webhook with status 'authorized' instead of 'captured'
        PaymentWebhookService.WebhookProcessingResult tamperedResult = webhookService.processPaymentWebhook(
                webhookId1,
                "payment.authorized", // Tampered / non-captured event
                rzpOrderId,
                rzpPaymentId,
                "authorized",
                new BigDecimal("2500.00")
        );

        assertEquals(
                PaymentWebhookService.WebhookProcessingResult.REJECTED_UNAUTHORIZED_STATUS,
                tamperedResult,
                "Uncaptured webhooks must be strictly rejected without crediting wallet"
        );

        // Verify wallet balance is still 0
        BigDecimal balanceAfterTamper = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        assertEquals(new BigDecimal("0.00"), balanceAfterTamper);

        // 2. Submit valid payment.captured webhook
        String webhookId2 = "wh_evt_valid_" + System.currentTimeMillis();
        PaymentWebhookService.WebhookProcessingResult validResult = webhookService.processPaymentWebhook(
                webhookId2,
                "payment.captured",
                rzpOrderId,
                rzpPaymentId,
                "captured",
                new BigDecimal("2500.00")
        );

        assertEquals(PaymentWebhookService.WebhookProcessingResult.PROCESSED_SUCCESS, validResult);

        // Verify wallet credited with 500.00
        BigDecimal balanceAfterCapture = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        assertEquals(new BigDecimal("500.00"), balanceAfterCapture);

        // Verify payment order status
        String orderStatus = adminJdbcTemplate.queryForObject(
                "SELECT status FROM payment_orders WHERE id = ?",
                String.class,
                orderId
        );
        assertEquals("SUCCESS", orderStatus);

        // 3. Deliver duplicate webhooks (same webhook ID, and repeated webhook with different ID but same payment ID)
        PaymentWebhookService.WebhookProcessingResult dup1 = webhookService.processPaymentWebhook(
                webhookId2, // Same webhook ID
                "payment.captured",
                rzpOrderId,
                rzpPaymentId,
                "captured",
                new BigDecimal("2500.00")
        );
        assertEquals(PaymentWebhookService.WebhookProcessingResult.ALREADY_PROCESSED_IDEMPOTENT, dup1);

        String webhookId3 = "wh_evt_retry_" + System.currentTimeMillis();
        PaymentWebhookService.WebhookProcessingResult dup2 = webhookService.processPaymentWebhook(
                webhookId3, // New webhook ID, but same payment
                "payment.captured",
                rzpOrderId,
                rzpPaymentId,
                "captured",
                new BigDecimal("2500.00")
        );
        assertEquals(PaymentWebhookService.WebhookProcessingResult.ALREADY_PROCESSED_IDEMPOTENT, dup2);

        // Verify wallet was NOT double-credited
        BigDecimal finalBalance = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        assertEquals(new BigDecimal("500.00"), finalBalance, "Duplicate webhooks must not increase balance");

        // Verify ledger has exactly 1 entry for this payment
        Integer txnCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM wallet_transactions WHERE organization_id = ? AND reference_id = ?",
                Integer.class,
                orgId,
                rzpPaymentId
        );
        assertEquals(1, txnCount, "Ledger must contain exactly 1 entry for this payment");
    }
}

