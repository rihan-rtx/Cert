package com.certgen.v2.controller;

import com.certgen.v2.service.PaymentWebhookService;
import com.certgen.v2.service.RazorpayPaymentService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

@RestController
@RequestMapping("/api/webhooks/razorpay")
public class RazorpayWebhookController {

    private static final Logger log = LoggerFactory.getLogger(RazorpayWebhookController.class);

    private final RazorpayPaymentService razorpayPaymentService;
    private final PaymentWebhookService paymentWebhookService;
    private final ObjectMapper objectMapper;

    public RazorpayWebhookController(
            RazorpayPaymentService razorpayPaymentService,
            PaymentWebhookService paymentWebhookService,
            ObjectMapper objectMapper) {
        this.razorpayPaymentService = razorpayPaymentService;
        this.paymentWebhookService = paymentWebhookService;
        this.objectMapper = objectMapper;
    }

    @PostMapping
    public ResponseEntity<Map<String, String>> handleRazorpayWebhook(
            @RequestHeader(value = "X-Razorpay-Signature", required = false) String signature,
            @RequestBody byte[] rawPayload
    ) {
        if (signature == null || !razorpayPaymentService.verifyWebhookSignature(rawPayload, signature)) {
            log.warn("Invalid Razorpay webhook signature received");
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", "Invalid webhook signature"));
        }

        try {
            JsonNode root = objectMapper.readTree(rawPayload);
            String eventType = root.path("event").asText("");
            
            // Unique webhook delivery event ID from Razorpay payload or header
            String webhookId = root.has("event_id") && !root.path("event_id").asText().isBlank()
                    ? root.path("event_id").asText()
                    : "wh_" + signature.substring(0, Math.min(signature.length(), 24));

            JsonNode paymentEntity = root.path("payload").path("payment").path("entity");
            String paymentId = paymentEntity.path("id").asText();
            String orderId = paymentEntity.path("order_id").asText();
            String paymentStatus = paymentEntity.path("status").asText();
            String currency = paymentEntity.has("currency") ? paymentEntity.path("currency").asText("INR") : "INR";

            BigDecimal amountInr = null;
            if (paymentEntity.has("amount")) {
                long amountPaise = paymentEntity.path("amount").asLong();
                amountInr = BigDecimal.valueOf(amountPaise).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
            }

            PaymentWebhookService.WebhookProcessingResult result = paymentWebhookService.processPaymentWebhook(
                    webhookId,
                    eventType,
                    orderId,
                    paymentId,
                    paymentStatus,
                    amountInr,
                    currency
            );

            return switch (result) {
                case PROCESSED_SUCCESS, ALREADY_PROCESSED_IDEMPOTENT ->
                        ResponseEntity.ok(Map.of("status", "ok", "result", result.name()));
                case REJECTED_UNAUTHORIZED_STATUS, REJECTED_AMOUNT_MISMATCH ->
                        ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", result.name()));
            };
        } catch (Exception e) {
            log.error("Failed to parse or process Razorpay webhook payload: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", "Malformed payload: " + e.getMessage()));
        }
    }
}
