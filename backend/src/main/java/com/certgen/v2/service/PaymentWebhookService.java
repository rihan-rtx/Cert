package com.certgen.v2.service;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/**
 * Service to reconcile incoming Razorpay webhooks across organizations.
 * Operates with superAdmin connection pool privileges to match external orders and credit wallets.
 */
@Service
public class PaymentWebhookService {

    private final JdbcTemplate jdbcTemplate;

    public PaymentWebhookService(@Qualifier("superAdminJdbcTemplate") JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public enum WebhookProcessingResult {
        PROCESSED_SUCCESS,
        ALREADY_PROCESSED_IDEMPOTENT,
        REJECTED_UNAUTHORIZED_STATUS
    }

    /**
     * Processes Razorpay webhooks with captured-status validation and strict deduplication.
     */
    @Transactional
    public WebhookProcessingResult processPaymentWebhook(
            String webhookId,
            String eventType,
            String razorpayOrderId,
            String razorpayPaymentId,
            String paymentStatus,
            BigDecimal amountInr
    ) {
        // Enforce captured status validation upfront
        if (!"payment.captured".equals(eventType) || !"captured".equalsIgnoreCase(paymentStatus)) {
            return WebhookProcessingResult.REJECTED_UNAUTHORIZED_STATUS;
        }

        // Webhook Idempotency Check via processed_webhooks
        Integer existingCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM processed_webhooks WHERE webhook_id = ?",
                Integer.class,
                webhookId
        );
        if (existingCount != null && existingCount > 0) {
            return WebhookProcessingResult.ALREADY_PROCESSED_IDEMPOTENT;
        }

        // Check if payment was already recorded in payment_orders
        Integer paymentRecorded = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM payment_orders WHERE razorpay_payment_id = ?",
                Integer.class,
                razorpayPaymentId
        );
        if (paymentRecorded != null && paymentRecorded > 0) {
            recordProcessedWebhook(webhookId, eventType, razorpayOrderId, razorpayPaymentId);
            return WebhookProcessingResult.ALREADY_PROCESSED_IDEMPOTENT;
        }

        // Look up payment order
        Map<String, Object> order;
        try {
            order = jdbcTemplate.queryForMap(
                    "SELECT id, organization_id, credits_awarded, status FROM payment_orders WHERE razorpay_order_id = ? FOR UPDATE",
                    razorpayOrderId
            );
        } catch (Exception e) {
            throw new IllegalArgumentException("Unknown razorpay_order_id: " + razorpayOrderId);
        }

        UUID orderId = (UUID) order.get("id");
        UUID organizationId = (UUID) order.get("organization_id");
        BigDecimal creditsAwarded = (BigDecimal) order.get("credits_awarded");
        String currentStatus = (String) order.get("status");

        if ("SUCCESS".equalsIgnoreCase(currentStatus)) {
            recordProcessedWebhook(webhookId, eventType, razorpayOrderId, razorpayPaymentId);
            return WebhookProcessingResult.ALREADY_PROCESSED_IDEMPOTENT;
        }

        // Update payment order with payment ID
        try {
            jdbcTemplate.update(
                    "UPDATE payment_orders SET razorpay_payment_id = ?, status = 'SUCCESS' WHERE id = ?",
                    razorpayPaymentId,
                    orderId
            );
        } catch (DataIntegrityViolationException e) {
            recordProcessedWebhook(webhookId, eventType, razorpayOrderId, razorpayPaymentId);
            return WebhookProcessingResult.ALREADY_PROCESSED_IDEMPOTENT;
        }

        // Top up organization wallet
        jdbcTemplate.update(
                "UPDATE wallets SET available_balance = available_balance + ?, updated_at = NOW() WHERE organization_id = ?",
                creditsAwarded,
                organizationId
        );

        BigDecimal balanceAfter = jdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                organizationId
        );

        // Record wallet transaction
        String walletId = jdbcTemplate.queryForObject(
                "SELECT id FROM wallets WHERE organization_id = ?",
                String.class,
                organizationId
        );

        String txnSql = "INSERT INTO wallet_transactions " +
                "(organization_id, wallet_id, idempotency_key, amount, type, reference_type, reference_id, balance_after) " +
                "VALUES (?, ?::uuid, ?, ?, 'TOP_UP', 'RAZORPAY_PAYMENT', ?, ?)";
        jdbcTemplate.update(txnSql, organizationId, walletId, "PAYMENT:" + razorpayPaymentId, creditsAwarded, razorpayPaymentId, balanceAfter);

        // Record processed webhook
        recordProcessedWebhook(webhookId, eventType, razorpayOrderId, razorpayPaymentId);

        return WebhookProcessingResult.PROCESSED_SUCCESS;
    }

    private void recordProcessedWebhook(String webhookId, String eventType, String orderId, String paymentId) {
        String payloadJson = String.format("{\"order_id\":\"%s\",\"payment_id\":\"%s\"}", orderId, paymentId);
        jdbcTemplate.update(
                "INSERT INTO processed_webhooks (webhook_id, source, event_type, payload) VALUES (?, 'RAZORPAY', ?, ?::jsonb) ON CONFLICT DO NOTHING",
                webhookId,
                eventType,
                payloadJson
        );
    }
}
