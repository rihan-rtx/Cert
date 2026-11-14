package com.certgen.v2.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/**
 * Service to reconcile incoming Razorpay webhooks across organizations.
 * Operates with superAdmin connection pool privileges and transaction manager
 * to match external orders and credit wallets atomically.
 */
@Service
public class PaymentWebhookService {

    private static final Logger log = LoggerFactory.getLogger(PaymentWebhookService.class);
    private final JdbcTemplate jdbcTemplate;
    private final Environment env;
    private java.util.function.Consumer<String> testHook;

    public PaymentWebhookService(
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate jdbcTemplate,
            Environment env) {
        this.jdbcTemplate = jdbcTemplate;
        this.env = env;
    }

    public void setTestHook(java.util.function.Consumer<String> testHook) {
        this.testHook = testHook;
    }

    public enum WebhookProcessingResult {
        PROCESSED_SUCCESS,
        ALREADY_PROCESSED_IDEMPOTENT,
        REJECTED_UNAUTHORIZED_STATUS,
        REJECTED_AMOUNT_MISMATCH
    }

    private boolean isProductionEnvironment() {
        if (env == null)
            return false;
        for (String profile : env.getActiveProfiles()) {
            if ("prod".equalsIgnoreCase(profile) || "production".equalsIgnoreCase(profile)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Backward-compatible overload defaulting currency to INR.
     */
    @Transactional(transactionManager = "superAdminTransactionManager", isolation = Isolation.READ_COMMITTED)
    public WebhookProcessingResult processPaymentWebhook(
            String webhookId,
            String eventType,
            String razorpayOrderId,
            String razorpayPaymentId,
            String paymentStatus,
            BigDecimal amountInr) {
        return processPaymentWebhook(webhookId, eventType, razorpayOrderId, razorpayPaymentId, paymentStatus, amountInr,
                "INR");
    }

    /**
     * Processes Razorpay webhooks with captured-status validation, amount
     * verification,
     * currency check, and atomic deduplication.
     */
    @Transactional(transactionManager = "superAdminTransactionManager", isolation = Isolation.READ_COMMITTED)
    public WebhookProcessingResult processPaymentWebhook(
            String webhookId,
            String eventType,
            String razorpayOrderId,
            String razorpayPaymentId,
            String paymentStatus,
            BigDecimal amountInr,
            String currency) {
        // 1. Currency validation
        if (currency != null && !"INR".equalsIgnoreCase(currency.trim())) {
            log.warn("Rejected webhook {}: unsupported currency {}", webhookId, currency);
            return WebhookProcessingResult.REJECTED_UNAUTHORIZED_STATUS;
        }

        // 2. Enforce captured status validation upfront
        if (!"payment.captured".equals(eventType) || !"captured".equalsIgnoreCase(paymentStatus)) {
            log.warn("Rejected webhook {}: eventType={}, paymentStatus={}", webhookId, eventType, paymentStatus);
            return WebhookProcessingResult.REJECTED_UNAUTHORIZED_STATUS;
        }

        // 3. Reject simulated orders/payments in production
        if (isProductionEnvironment()) {
            if ((razorpayOrderId != null && razorpayOrderId.startsWith("order_test_"))
                    || (razorpayPaymentId != null && razorpayPaymentId.startsWith("pay_test_"))) {
                log.error("Rejected simulated payment in production environment: order={}, payment={}", razorpayOrderId,
                        razorpayPaymentId);
                return WebhookProcessingResult.REJECTED_UNAUTHORIZED_STATUS;
            }
        }

        // 4. Atomic insert-first into processed_webhooks for webhook_id deduplication
        String payloadJson = String.format("{\"order_id\":\"%s\",\"payment_id\":\"%s\"}", razorpayOrderId,
                razorpayPaymentId);
        int whInserted = jdbcTemplate.update(
                "INSERT INTO processed_webhooks (webhook_id, source, event_type, payload) VALUES (?, 'RAZORPAY', ?, ?::jsonb) ON CONFLICT (webhook_id) DO NOTHING",
                webhookId,
                eventType,
                payloadJson);
        if (whInserted == 0) {
            log.info("Webhook {} already processed idempotently (duplicate webhook_id)", webhookId);
            return WebhookProcessingResult.ALREADY_PROCESSED_IDEMPOTENT;
        }

        if (testHook != null) {
            testHook.accept("AFTER_WEBHOOK_INSERT");
        }

        // 5. Look up payment order with row lock
        Map<String, Object> order;
        try {
            order = jdbcTemplate.queryForMap(
                    "SELECT id, organization_id, amount_inr, credits_awarded, status FROM payment_orders WHERE razorpay_order_id = ? FOR UPDATE",
                    razorpayOrderId);
        } catch (Exception e) {
            throw new IllegalArgumentException("Unknown razorpay_order_id: " + razorpayOrderId);
        }

        UUID organizationId = (UUID) order.get("organization_id");
        BigDecimal expectedAmount = (BigDecimal) order.get("amount_inr");
        BigDecimal creditsAwarded = (BigDecimal) order.get("credits_awarded");
        String currentStatus = (String) order.get("status");

        // 6. Verify amount
        if (amountInr != null && expectedAmount != null && expectedAmount.compareTo(amountInr) != 0) {
            log.error("Payment amount mismatch for order {}: expected={}, received={}", razorpayOrderId, expectedAmount,
                    amountInr);
            return WebhookProcessingResult.REJECTED_AMOUNT_MISMATCH;
        }

        // 7. Check if order was already successfully completed
        if ("SUCCESS".equalsIgnoreCase(currentStatus)) {
            log.info("Payment order {} already marked SUCCESS, skipping wallet credit", razorpayOrderId);
            return WebhookProcessingResult.ALREADY_PROCESSED_IDEMPOTENT;
        }

        // 8. Atomic conditional claim on payment order
        int orderClaimed = jdbcTemplate.update(
                "UPDATE payment_orders SET razorpay_payment_id = ?, status = 'SUCCESS' WHERE razorpay_order_id = ? AND status = 'PENDING'",
                razorpayPaymentId,
                razorpayOrderId);
        if (orderClaimed == 0) {
            log.info("Payment order {} could not be claimed (not PENDING or already processed)", razorpayOrderId);
            return WebhookProcessingResult.ALREADY_PROCESSED_IDEMPOTENT;
        }

        if (testHook != null) {
            testHook.accept("AFTER_ORDER_CLAIM");
        }

        // 9. Ensure organization wallet exists
        jdbcTemplate.update(
                "INSERT INTO wallets (id, organization_id, available_balance, reserved_balance, updated_at) " +
                        "VALUES (uuid_generate_v4(), ?, 0.00, 0.00, NOW()) ON CONFLICT (organization_id) DO NOTHING",
                organizationId);

        // 10. Top up organization wallet
        jdbcTemplate.update(
                "UPDATE wallets SET available_balance = available_balance + ?, updated_at = NOW() WHERE organization_id = ?",
                creditsAwarded,
                organizationId);

        BigDecimal balanceAfter = jdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                organizationId);

        if (testHook != null) {
            testHook.accept("AFTER_WALLET_UPDATE");
        }

        // 11. Record wallet transaction with idempotency key
        String walletId = jdbcTemplate.queryForObject(
                "SELECT id FROM wallets WHERE organization_id = ?",
                String.class,
                organizationId);

        String txnSql = "INSERT INTO wallet_transactions " +
                "(organization_id, wallet_id, idempotency_key, amount, type, reference_type, reference_id, balance_after) "
                +
                "VALUES (?, ?::uuid, ?, ?, 'TOP_UP', 'RAZORPAY_PAYMENT', ?, ?) ON CONFLICT (idempotency_key) DO NOTHING";
        jdbcTemplate.update(txnSql, organizationId, walletId, "PAYMENT:" + razorpayPaymentId, creditsAwarded,
                razorpayPaymentId, balanceAfter);

        if (testHook != null) {
            testHook.accept("AFTER_LEDGER_INSERT");
        }

        log.info("Successfully processed payment {} for order {}: credited {} credits to org {}",
                razorpayPaymentId, razorpayOrderId, creditsAwarded, organizationId);

        return WebhookProcessingResult.PROCESSED_SUCCESS;
    }
}
