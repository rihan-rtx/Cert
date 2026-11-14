package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.dto.CreatePaymentOrderRequest;
import com.certgen.v2.dto.SingleCertificateIssueRequest;
import com.certgen.v2.security.JwtTokenService;
import com.certgen.v2.security.TenantContextHolder;
import com.certgen.v2.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.codec.binary.Hex;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
@DisplayName("Phase 4: Credit Wallet, Dynamic Pricing & Razorpay Webhook Integration Tests")
public class RazorpayAndBillingIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private WalletService walletService;

    @Autowired
    private PricingService pricingService;

    @Autowired
    private CreditPackageService creditPackageService;

    @Autowired
    private RazorpayPaymentService razorpayPaymentService;

    @Autowired
    private PaymentWebhookService paymentWebhookService;

    @Autowired
    private CertificateIssuanceService certificateService;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private ObjectMapper objectMapper;

    private static final String TEST_WEBHOOK_SECRET = "rzp_webhook_secret_placeholder";

    private String calculateWebhookSignature(byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(TEST_WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return Hex.encodeHexString(mac.doFinal(body));
    }

    @Test
    @DisplayName("Single issuance: insufficient balance throws 402 exception")
    void testInsufficientBalanceSingleIssuance() {
        UUID orgId = createTestOrganization("Zero Balance Org", "zero-org-" + UUID.randomUUID());
        initializeWallet(orgId, BigDecimal.ZERO, BigDecimal.ZERO);
        UUID versionId = createTestTemplateVersion(orgId);

        SingleCertificateIssueRequest req = new SingleCertificateIssueRequest();
        req.setTemplateVersionId(versionId);
        req.setRecipientName("Broke User");
        req.setRecipientEmail("broke@example.com");
        req.setCourseName("Intro to Credits");
        req.setIssueDate(LocalDate.now());

        assertThrows(WalletService.InsufficientFundsException.class, () -> {
            certificateService.issueSingleCertificate(orgId, req);
        });

        // Verify zero certificates issued
        Integer count = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM certificates WHERE organization_id = ?",
                Integer.class,
                orgId
        );
        assertEquals(0, count);
    }

    @Test
    @DisplayName("Single issuance: successful charge debits wallet and records HOLD & CHARGE ledger entries")
    void testSuccessfulSingleIssuanceCharge() {
        UUID orgId = createTestOrganization("Funded Org", "funded-org-" + UUID.randomUUID());
        initializeWallet(orgId, new BigDecimal("10.00"), BigDecimal.ZERO);
        UUID versionId = createTestTemplateVersion(orgId);

        SingleCertificateIssueRequest req = new SingleCertificateIssueRequest();
        req.setTemplateVersionId(versionId);
        req.setRecipientName("Alice Smith");
        req.setRecipientEmail("alice.smith@example.com");
        req.setCourseName("Advanced Cloud Architecture");
        req.setIssueDate(LocalDate.now());

        var cert = certificateService.issueSingleCertificate(orgId, req);
        assertNotNull(cert);

        // Verify balance debited
        BigDecimal avail = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        BigDecimal reserved = adminJdbcTemplate.queryForObject(
                "SELECT reserved_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        assertEquals(new BigDecimal("9.00"), avail);
        assertEquals(new BigDecimal("0.00"), reserved);

        // Verify ledger entries
        List<String> txnTypes = adminJdbcTemplate.query(
                "SELECT type FROM wallet_transactions WHERE organization_id = ? ORDER BY created_at ASC",
                (rs, rowNum) -> rs.getString("type"),
                orgId
        );
        assertTrue(txnTypes.contains("HOLD"), "Ledger must contain HOLD");
        assertTrue(txnTypes.contains("CHARGE"), "Ledger must contain CHARGE");
    }

    @Test
    @DisplayName("Single issuance: duplicate collision releases reserved credit back to available balance")
    void testDuplicateSingleIssuanceRefundsCredit() {
        UUID orgId = createTestOrganization("Duplicate Org", "dup-org-" + UUID.randomUUID());
        initializeWallet(orgId, new BigDecimal("10.00"), BigDecimal.ZERO);
        UUID versionId = createTestTemplateVersion(orgId);

        SingleCertificateIssueRequest req1 = new SingleCertificateIssueRequest();
        req1.setTemplateVersionId(versionId);
        req1.setRecipientName("Bob Jones");
        req1.setRecipientEmail("bob.duplicate@example.com");
        req1.setCourseName("Kubernetes Mastery");
        req1.setDuplicatePolicy("STRICT");

        var cert1 = certificateService.issueSingleCertificate(orgId, req1);
        assertNotNull(cert1);

        // Balance should be 9.00 after first issuance
        BigDecimal balanceAfterFirst = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        assertEquals(new BigDecimal("9.00"), balanceAfterFirst);

        // Second issuance identical recipient & course with STRICT policy -> must fail duplicate check
        SingleCertificateIssueRequest req2 = new SingleCertificateIssueRequest();
        req2.setTemplateVersionId(versionId);
        req2.setRecipientName("Bob Jones");
        req2.setRecipientEmail("bob.duplicate@example.com");
        req2.setCourseName("Kubernetes Mastery");
        req2.setDuplicatePolicy("STRICT");

        assertThrows(CertificateIssuanceService.DuplicateCertificateException.class, () -> {
            certificateService.issueSingleCertificate(orgId, req2);
        });

        // Balance must remain 9.00 (the reserved 1.00 credit was refunded on duplicate failure)
        BigDecimal balanceAfterDup = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        BigDecimal reservedAfterDup = adminJdbcTemplate.queryForObject(
                "SELECT reserved_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        assertEquals(new BigDecimal("9.00"), balanceAfterDup, "Reserved credit must be returned to available balance on duplicate failure");
        assertEquals(new BigDecimal("0.00"), reservedAfterDup, "Reserved balance must be zero");

        // Verify refund transaction recorded
        List<String> types = adminJdbcTemplate.query(
                "SELECT type FROM wallet_transactions WHERE organization_id = ? ORDER BY created_at ASC",
                (rs, rowNum) -> rs.getString("type"),
                orgId
        );
        assertTrue(types.contains("REFUND"), "Ledger must contain REFUND for the failed duplicate attempt");
    }

    @Test
    @DisplayName("Dynamic pricing: global fallback and organization override isolation")
    void testDynamicPricingFallbackAndOverride() {
        UUID orgA = createTestOrganization("Org Alpha", "org-alpha-" + UUID.randomUUID());
        UUID orgB = createTestOrganization("Org Beta", "org-beta-" + UUID.randomUUID());

        // Global fallback
        BigDecimal standardCostA = pricingService.getEffectiveCreditCost(orgA, "STANDARD");
        assertEquals(new BigDecimal("1.00"), standardCostA);

        BigDecimal qrCostA = pricingService.getEffectiveCreditCost(orgA, "QR_VERIFIED");
        assertEquals(new BigDecimal("1.50"), qrCostA);

        // Org B Override
        pricingService.upsertOrgOverride(orgB, "STANDARD", new BigDecimal("0.65"), true);

        BigDecimal standardCostB = pricingService.getEffectiveCreditCost(orgB, "STANDARD");
        assertEquals(new BigDecimal("0.65"), standardCostB, "Org B must receive its specific override");

        // Org A must remain untouched
        BigDecimal standardCostAAfter = pricingService.getEffectiveCreditCost(orgA, "STANDARD");
        assertEquals(new BigDecimal("1.00"), standardCostAAfter, "Org A must still resolve global fallback 1.00");
    }

    @Test
    @DisplayName("Razorpay checkout: order creation and server-side signature verification")
    void testRazorpayOrderCreationAndSignatureVerification() throws Exception {
        UUID orgId = createTestOrganization("Razorpay Org", "rzp-org-" + UUID.randomUUID());
        var pkg = creditPackageService.createPackage("Special Growth Pack", new BigDecimal("1500.00"), new BigDecimal("1299.00"), true);

        String token = jwtTokenService.generateTenantToken(UUID.randomUUID(), orgId, "rzp.user@example.com", "ORG_ADMIN");

        // Create Payment Order via REST
        CreatePaymentOrderRequest req = new CreatePaymentOrderRequest(pkg.id());
        String res = mockMvc.perform(post("/api/wallets/orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.razorpayOrderId").exists())
                .andExpect(jsonPath("$.amountInr").value(1299.00))
                .andExpect(jsonPath("$.creditsAwarded").value(1500.00))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();

        String razorpayOrderId = objectMapper.readTree(res).get("razorpayOrderId").asText();
        assertNotNull(razorpayOrderId);

        // Verify order in database
        String dbStatus = adminJdbcTemplate.queryForObject(
                "SELECT status FROM payment_orders WHERE razorpay_order_id = ?",
                String.class,
                razorpayOrderId
        );
        assertEquals("PENDING", dbStatus);

        // Verify payment signature algorithm
        String testPaymentId = "pay_test_" + UUID.randomUUID().toString().substring(0, 8);
        String payload = razorpayOrderId + "|" + testPaymentId;
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("rzp_secret_placeholder".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String validSig = Hex.encodeHexString(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));

        assertTrue(razorpayPaymentService.verifyPaymentSignature(razorpayOrderId, testPaymentId, validSig));
        assertFalse(razorpayPaymentService.verifyPaymentSignature(razorpayOrderId, testPaymentId, "invalid_tampered_sig"));
    }

    @Test
    @DisplayName("Razorpay webhook: authorized event must be rejected without crediting wallet")
    void testWebhookAuthorizedStatusMustNotCredit() throws Exception {
        UUID orgId = createTestOrganization("Webhook Org 1", "wh-org-1-" + UUID.randomUUID());
        initializeWallet(orgId, new BigDecimal("50.00"), BigDecimal.ZERO);
        var pkg = creditPackageService.createPackage("Webhook Pack 1", new BigDecimal("500.00"), new BigDecimal("499.00"), true);
        var order = razorpayPaymentService.createPaymentOrder(orgId, pkg.id());

        // Construct webhook payload with status = 'authorized' (not captured)
        String payload = String.format("""
                {
                  "event": "payment.authorized",
                  "event_id": "wh_evt_%s",
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "pay_auth_test_1",
                        "order_id": "%s",
                        "status": "authorized",
                        "amount": 49900
                      }
                    }
                  }
                }
                """, UUID.randomUUID(), order.razorpayOrderId());

        byte[] rawBytes = payload.getBytes(StandardCharsets.UTF_8);
        String signature = calculateWebhookSignature(rawBytes);

        mockMvc.perform(post("/api/webhooks/razorpay")
                        .header("X-Razorpay-Signature", signature)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawBytes))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("REJECTED_UNAUTHORIZED_STATUS"));

        // Verify wallet was NOT credited
        BigDecimal balance = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        assertEquals(new BigDecimal("50.00"), balance, "Wallet must not be credited on non-captured event");
    }

    @Test
    @DisplayName("Razorpay webhook: captured status credits wallet exactly once under concurrent duplicates")
    void testWebhookCapturedCreditsWalletExactlyOnce() throws Exception {
        UUID orgId = createTestOrganization("Webhook Org 2", "wh-org-2-" + UUID.randomUUID());
        initializeWallet(orgId, new BigDecimal("100.00"), BigDecimal.ZERO);
        var pkg = creditPackageService.createPackage("Top Up Pack", new BigDecimal("2500.00"), new BigDecimal("1999.00"), true);
        var order = razorpayPaymentService.createPaymentOrder(orgId, pkg.id());

        String paymentId = "pay_captured_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String eventId = "evt_" + UUID.randomUUID();

        String payload = String.format("""
                {
                  "event": "payment.captured",
                  "event_id": "%s",
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "%s",
                        "order_id": "%s",
                        "status": "captured",
                        "amount": 199900
                      }
                    }
                  }
                }
                """, eventId, paymentId, order.razorpayOrderId());

        byte[] rawBytes = payload.getBytes(StandardCharsets.UTF_8);
        String signature = calculateWebhookSignature(rawBytes);

        // Fire 3 concurrent duplicate deliveries of the webhook
        int threads = 3;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch endGate = new CountDownLatch(threads);
        AtomicInteger okCount = new AtomicInteger(0);

        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                try {
                    startGate.await();
                    mockMvc.perform(post("/api/webhooks/razorpay")
                                    .header("X-Razorpay-Signature", signature)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(rawBytes))
                            .andExpect(status().isOk());
                    okCount.incrementAndGet();
                } catch (Exception e) {
                    e.printStackTrace();
                } finally {
                    endGate.countDown();
                }
            });
        }

        startGate.countDown();
        assertTrue(endGate.await(10, TimeUnit.SECONDS));
        executor.shutdown();

        assertEquals(threads, okCount.get(), "All duplicate webhooks must return 200 OK idempotently");

        // Verify wallet balance: Exactly 100.00 + 2500.00 = 2600.00
        BigDecimal balance = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        assertEquals(new BigDecimal("2600.00"), balance, "Wallet must be credited exactly once");

        // Verify payment order status and payment ID
        String orderStatus = adminJdbcTemplate.queryForObject(
                "SELECT status FROM payment_orders WHERE id = ?",
                String.class,
                order.id()
        );
        String linkedPaymentId = adminJdbcTemplate.queryForObject(
                "SELECT razorpay_payment_id FROM payment_orders WHERE id = ?",
                String.class,
                order.id()
        );
        assertEquals("SUCCESS", orderStatus);
        assertEquals(paymentId, linkedPaymentId);

        // Verify exactly one TOP_UP entry in wallet_transactions
        Integer topUpCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM wallet_transactions WHERE organization_id = ? AND type = 'TOP_UP' AND reference_id = ?",
                Integer.class,
                orgId,
                paymentId
        );
        assertEquals(1, topUpCount, "Must have exactly 1 ledger transaction for this payment");
    }

    @Test
    @DisplayName("Razorpay webhook: amount mismatch is rejected with 400")
    void testWebhookAmountMismatchRejection() throws Exception {
        UUID orgId = createTestOrganization("Amount Mismatch Org", "mismatch-org-" + UUID.randomUUID());
        initializeWallet(orgId, new BigDecimal("10.00"), BigDecimal.ZERO);
        var pkg = creditPackageService.createPackage("High Value Pack", new BigDecimal("5000.00"), new BigDecimal("4999.00"), true);
        var order = razorpayPaymentService.createPaymentOrder(orgId, pkg.id());

        // Webhook sends only 10000 paise (₹100) instead of ₹4999
        String payload = String.format("""
                {
                  "event": "payment.captured",
                  "event_id": "wh_mismatch_%s",
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "pay_underpaid_%s",
                        "order_id": "%s",
                        "status": "captured",
                        "amount": 10000
                      }
                    }
                  }
                }
                """, UUID.randomUUID(), UUID.randomUUID(), order.razorpayOrderId());

        byte[] rawBytes = payload.getBytes(StandardCharsets.UTF_8);
        String signature = calculateWebhookSignature(rawBytes);

        mockMvc.perform(post("/api/webhooks/razorpay")
                        .header("X-Razorpay-Signature", signature)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawBytes))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("REJECTED_AMOUNT_MISMATCH"));

        // Balance untouched
        BigDecimal balance = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        assertEquals(new BigDecimal("10.00"), balance);
    }

    @Test
    @DisplayName("Razorpay webhook: non-INR currency is rejected with 400")
    void testWebhookCurrencyMismatchRejection() throws Exception {
        UUID orgId = createTestOrganization("Currency Mismatch Org", "curr-org-" + UUID.randomUUID());
        initializeWallet(orgId, new BigDecimal("25.00"), BigDecimal.ZERO);
        var pkg = creditPackageService.createPackage("USD Pack", new BigDecimal("100.00"), new BigDecimal("100.00"), true);
        var order = razorpayPaymentService.createPaymentOrder(orgId, pkg.id());

        String payload = String.format("""
                {
                  "event": "payment.captured",
                  "event_id": "wh_curr_%s",
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "pay_usd_%s",
                        "order_id": "%s",
                        "status": "captured",
                        "amount": 10000,
                        "currency": "USD"
                      }
                    }
                  }
                }
                """, UUID.randomUUID(), UUID.randomUUID(), order.razorpayOrderId());

        byte[] rawBytes = payload.getBytes(StandardCharsets.UTF_8);
        String signature = calculateWebhookSignature(rawBytes);

        mockMvc.perform(post("/api/webhooks/razorpay")
                        .header("X-Razorpay-Signature", signature)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rawBytes))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("REJECTED_UNAUTHORIZED_STATUS"));

        // Balance untouched
        BigDecimal balance = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        assertEquals(new BigDecimal("25.00"), balance);
    }

    @Test
    @DisplayName("Batch settlement: atomic settlement and crash-recovery idempotency")
    void testBatchSettlementCrashRecoveryIdempotency() {
        UUID orgId = createTestOrganization("Batch Settlement Org", "batch-settle-" + UUID.randomUUID());
        initializeWallet(orgId, new BigDecimal("500.00"), BigDecimal.ZERO);

        // Create dummy template version for foreign key
        UUID templateId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO templates (id, organization_id, name) VALUES (?, ?, 'Batch Tpl')",
                templateId, orgId
        );
        UUID versionId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO template_versions (id, organization_id, template_id, version_number, background_file_url, background_type, page_width, page_height, orientation, layout_json) " +
                "VALUES (?, ?, ?, 1, 'https://example.com/bg.pdf', 'PDF', 842, 595, 'LANDSCAPE', '{\"elements\":[]}'::jsonb)",
                versionId, orgId, templateId
        );

        UUID batchId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO batch_jobs (id, organization_id, template_version_id, status, total_records, processed_records, successful_records, failed_records, credits_reserved, credits_charged) " +
                "VALUES (?, ?, ?, 'PROCESSING', 300, 300, 200, 100, 300.00, 0.00)",
                batchId, orgId, versionId
        );

        // Reserve 300 credits
        walletService.reserveCredits(orgId, new BigDecimal("300.00"), batchId);

        BigDecimal balanceAfterReserve = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        BigDecimal reservedAfterReserve = adminJdbcTemplate.queryForObject(
                "SELECT reserved_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        assertEquals(new BigDecimal("200.00"), balanceAfterReserve);
        assertEquals(new BigDecimal("300.00"), reservedAfterReserve);

        // Stage 1 settlement: 200 successes charged, 100 failures refunded
        walletService.settleBatch(orgId, batchId, new BigDecimal("200.00"), new BigDecimal("100.00"));

        BigDecimal balanceAfterSettle = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        BigDecimal reservedAfterSettle = adminJdbcTemplate.queryForObject(
                "SELECT reserved_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        BigDecimal chargedInBatch = adminJdbcTemplate.queryForObject(
                "SELECT credits_charged FROM batch_jobs WHERE id = ?",
                BigDecimal.class,
                batchId
        );

        assertEquals(new BigDecimal("300.00"), balanceAfterSettle, "Available balance should be original 500 minus 200 charge = 300");
        assertEquals(new BigDecimal("0.00"), reservedAfterSettle, "Reserved balance should be 0");
        assertEquals(new BigDecimal("200.00"), chargedInBatch, "batch_jobs credits_charged should be 200.00");

        // Verify ledger transactions
        Integer chargeCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM wallet_transactions WHERE organization_id = ? AND reference_type = 'BATCH_JOB' AND reference_id = ? AND type = 'CHARGE'",
                Integer.class, orgId, batchId.toString()
        );
        Integer refundCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM wallet_transactions WHERE organization_id = ? AND reference_type = 'BATCH_JOB' AND reference_id = ? AND type = 'REFUND'",
                Integer.class, orgId, batchId.toString()
        );
        assertEquals(1, chargeCount);
        assertEquals(1, refundCount);

        // Stage 2: Simulate retry / duplicate settlement call after worker restart
        assertDoesNotThrow(() ->
                walletService.settleBatch(orgId, batchId, new BigDecimal("200.00"), new BigDecimal("100.00"))
        );

        // Verify balances remain identical and not double-charged or double-refunded
        BigDecimal finalAvailable = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        BigDecimal finalReserved = adminJdbcTemplate.queryForObject(
                "SELECT reserved_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        assertEquals(new BigDecimal("300.00"), finalAvailable, "Balance must not change on duplicate settlement");
        assertEquals(new BigDecimal("0.00"), finalReserved, "Reserved must remain 0");

        Integer finalChargeCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM wallet_transactions WHERE organization_id = ? AND reference_type = 'BATCH_JOB' AND reference_id = ? AND type = 'CHARGE'",
                Integer.class, orgId, batchId.toString()
        );
        assertEquals(1, finalChargeCount, "Ledger must still have exactly 1 charge entry");
    }

    @Test
    @DisplayName("Production safety: rejects placeholder keys and simulated orders in prod profile")
    void testProductionSafetyChecks() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        RazorpayPaymentService prodService = new RazorpayPaymentService(
                creditPackageService,
                null,
                null,
                prodEnv,
                "rzp_test_placeholder",
                "secret",
                "webhook_secret"
        );

        assertThrows(IllegalStateException.class, prodService::validateConfiguration,
                "Must throw IllegalStateException if running in prod profile with placeholder key");
    }

    @Test
    @DisplayName("Transaction atomicity: failure after webhook insert rolls back entire transaction")
    void testFailureAfterWebhookInsertRollsBackEntireTransaction() {
        UUID orgId = createTestOrganization("Rollback Org 1", "rb-org-1-" + UUID.randomUUID());
        initializeWallet(orgId, new BigDecimal("100.00"), BigDecimal.ZERO);
        var pkg = creditPackageService.createPackage("Rollback Pack 1", new BigDecimal("500.00"), new BigDecimal("499.00"), true);
        var order = razorpayPaymentService.createPaymentOrder(orgId, pkg.id());

        String webhookId = "wh_fail_insert_" + UUID.randomUUID();
        String paymentId = "pay_fail_insert_" + UUID.randomUUID();

        paymentWebhookService.setTestHook(checkpoint -> {
            if ("AFTER_WEBHOOK_INSERT".equals(checkpoint)) {
                throw new RuntimeException("Simulated failure after webhook insert");
            }
        });

        try {
            assertThrows(RuntimeException.class, () ->
                    paymentWebhookService.processPaymentWebhook(
                            webhookId, "payment.captured", order.razorpayOrderId(), paymentId, "captured", new BigDecimal("499.00"), "INR"
                    )
            );

            // Verify total rollback
            Integer whCount = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM processed_webhooks WHERE webhook_id = ?",
                    Integer.class, webhookId
            );
            assertEquals(0, whCount, "processed_webhooks must roll back");

            String orderStatus = adminJdbcTemplate.queryForObject(
                    "SELECT status FROM payment_orders WHERE id = ?",
                    String.class, order.id()
            );
            assertEquals("PENDING", orderStatus, "Order must remain PENDING");

            BigDecimal balance = adminJdbcTemplate.queryForObject(
                    "SELECT available_balance FROM wallets WHERE organization_id = ?",
                    BigDecimal.class, orgId
            );
            assertEquals(new BigDecimal("100.00"), balance, "Wallet balance must be unchanged");
        } finally {
            paymentWebhookService.setTestHook(null);
        }

        // Retry without hook -> succeeds cleanly
        var result = paymentWebhookService.processPaymentWebhook(
                webhookId, "payment.captured", order.razorpayOrderId(), paymentId, "captured", new BigDecimal("499.00"), "INR"
        );
        assertEquals(PaymentWebhookService.WebhookProcessingResult.PROCESSED_SUCCESS, result);

        BigDecimal balanceAfterRetry = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class, orgId
        );
        assertEquals(new BigDecimal("600.00"), balanceAfterRetry, "Wallet must be credited on retry");
    }

    @Test
    @DisplayName("Transaction atomicity: failure after order claim rolls back entire transaction")
    void testFailureAfterOrderClaimRollsBackEntireTransaction() {
        UUID orgId = createTestOrganization("Rollback Org 2", "rb-org-2-" + UUID.randomUUID());
        initializeWallet(orgId, new BigDecimal("50.00"), BigDecimal.ZERO);
        var pkg = creditPackageService.createPackage("Rollback Pack 2", new BigDecimal("250.00"), new BigDecimal("249.00"), true);
        var order = razorpayPaymentService.createPaymentOrder(orgId, pkg.id());

        String webhookId = "wh_fail_claim_" + UUID.randomUUID();
        String paymentId = "pay_fail_claim_" + UUID.randomUUID();

        paymentWebhookService.setTestHook(checkpoint -> {
            if ("AFTER_ORDER_CLAIM".equals(checkpoint)) {
                throw new RuntimeException("Simulated crash after order claim");
            }
        });

        try {
            assertThrows(RuntimeException.class, () ->
                    paymentWebhookService.processPaymentWebhook(
                            webhookId, "payment.captured", order.razorpayOrderId(), paymentId, "captured", new BigDecimal("249.00"), "INR"
                    )
            );

            // Verify order claim rolled back to PENDING and razorpay_payment_id is NULL
            String orderStatus = adminJdbcTemplate.queryForObject(
                    "SELECT status FROM payment_orders WHERE id = ?",
                    String.class, order.id()
            );
            String linkedPaymentId = adminJdbcTemplate.queryForObject(
                    "SELECT razorpay_payment_id FROM payment_orders WHERE id = ?",
                    String.class, order.id()
            );
            assertEquals("PENDING", orderStatus);
            assertNull(linkedPaymentId);

            Integer whCount = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM processed_webhooks WHERE webhook_id = ?",
                    Integer.class, webhookId
            );
            assertEquals(0, whCount);

            BigDecimal balance = adminJdbcTemplate.queryForObject(
                    "SELECT available_balance FROM wallets WHERE organization_id = ?",
                    BigDecimal.class, orgId
            );
            assertEquals(new BigDecimal("50.00"), balance);
        } finally {
            paymentWebhookService.setTestHook(null);
        }

        // Retry succeeds cleanly
        var result = paymentWebhookService.processPaymentWebhook(
                webhookId, "payment.captured", order.razorpayOrderId(), paymentId, "captured", new BigDecimal("249.00"), "INR"
        );
        assertEquals(PaymentWebhookService.WebhookProcessingResult.PROCESSED_SUCCESS, result);
        BigDecimal finalBalance = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class, orgId
        );
        assertEquals(new BigDecimal("300.00"), finalBalance);
    }

    @Test
    @DisplayName("Transaction atomicity: failure after wallet update rolls back wallet balance and order claim")
    void testFailureAfterWalletUpdateRollsBackEntireTransaction() {
        UUID orgId = createTestOrganization("Rollback Org 3", "rb-org-3-" + UUID.randomUUID());
        initializeWallet(orgId, new BigDecimal("75.00"), BigDecimal.ZERO);
        var pkg = creditPackageService.createPackage("Rollback Pack 3", new BigDecimal("100.00"), new BigDecimal("99.00"), true);
        var order = razorpayPaymentService.createPaymentOrder(orgId, pkg.id());

        String webhookId = "wh_fail_wallet_" + UUID.randomUUID();
        String paymentId = "pay_fail_wallet_" + UUID.randomUUID();

        paymentWebhookService.setTestHook(checkpoint -> {
            if ("AFTER_WALLET_UPDATE".equals(checkpoint)) {
                throw new RuntimeException("Simulated crash right after wallet top-up before ledger");
            }
        });

        try {
            assertThrows(RuntimeException.class, () ->
                    paymentWebhookService.processPaymentWebhook(
                            webhookId, "payment.captured", order.razorpayOrderId(), paymentId, "captured", new BigDecimal("99.00"), "INR"
                    )
            );

            // Balance must NOT have been updated
            BigDecimal balance = adminJdbcTemplate.queryForObject(
                    "SELECT available_balance FROM wallets WHERE organization_id = ?",
                    BigDecimal.class, orgId
            );
            assertEquals(new BigDecimal("75.00"), balance, "Wallet top-up must roll back completely");

            String orderStatus = adminJdbcTemplate.queryForObject(
                    "SELECT status FROM payment_orders WHERE id = ?",
                    String.class, order.id()
            );
            assertEquals("PENDING", orderStatus, "Order status must roll back to PENDING");

            Integer txnCount = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM wallet_transactions WHERE organization_id = ? AND reference_id = ?",
                    Integer.class, orgId, paymentId
            );
            assertEquals(0, txnCount, "No partial ledger entry may exist");
        } finally {
            paymentWebhookService.setTestHook(null);
        }

        // Retry succeeds
        var result = paymentWebhookService.processPaymentWebhook(
                webhookId, "payment.captured", order.razorpayOrderId(), paymentId, "captured", new BigDecimal("99.00"), "INR"
        );
        assertEquals(PaymentWebhookService.WebhookProcessingResult.PROCESSED_SUCCESS, result);
        BigDecimal finalBalance = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class, orgId
        );
        assertEquals(new BigDecimal("175.00"), finalBalance);
    }

    @Test
    @DisplayName("Concurrency: two concurrent webhooks with DIFFERENT webhook IDs for the same payment serialize safely")
    void testConcurrentDifferentWebhooksForSamePaymentOrderSerializedSafely() throws Exception {
        UUID orgId = createTestOrganization("Concurrent Diff WH Org", "diff-wh-" + UUID.randomUUID());
        initializeWallet(orgId, new BigDecimal("20.00"), BigDecimal.ZERO);
        var pkg = creditPackageService.createPackage("Diff WH Pack", new BigDecimal("1000.00"), new BigDecimal("999.00"), true);
        var order = razorpayPaymentService.createPaymentOrder(orgId, pkg.id());

        String paymentId = "pay_diff_" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        String eventId1 = "evt_diff_1_" + UUID.randomUUID();
        String eventId2 = "evt_diff_2_" + UUID.randomUUID();

        String payload1 = String.format("""
                {
                  "event": "payment.captured",
                  "event_id": "%s",
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "%s",
                        "order_id": "%s",
                        "status": "captured",
                        "amount": 99900,
                        "currency": "INR"
                      }
                    }
                  }
                }
                """, eventId1, paymentId, order.razorpayOrderId());

        String payload2 = String.format("""
                {
                  "event": "payment.captured",
                  "event_id": "%s",
                  "payload": {
                    "payment": {
                      "entity": {
                        "id": "%s",
                        "order_id": "%s",
                        "status": "captured",
                        "amount": 99900,
                        "currency": "INR"
                      }
                    }
                  }
                }
                """, eventId2, paymentId, order.razorpayOrderId());

        byte[] bytes1 = payload1.getBytes(StandardCharsets.UTF_8);
        byte[] bytes2 = payload2.getBytes(StandardCharsets.UTF_8);
        String sig1 = calculateWebhookSignature(bytes1);
        String sig2 = calculateWebhookSignature(bytes2);

        int threads = 2;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch endGate = new CountDownLatch(threads);
        AtomicInteger okCount = new AtomicInteger(0);

        executor.submit(() -> {
            try {
                startGate.await();
                mockMvc.perform(post("/api/webhooks/razorpay")
                                .header("X-Razorpay-Signature", sig1)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bytes1))
                        .andExpect(status().isOk());
                okCount.incrementAndGet();
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                endGate.countDown();
            }
        });

        executor.submit(() -> {
            try {
                startGate.await();
                mockMvc.perform(post("/api/webhooks/razorpay")
                                .header("X-Razorpay-Signature", sig2)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(bytes2))
                        .andExpect(status().isOk());
                okCount.incrementAndGet();
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                endGate.countDown();
            }
        });

        startGate.countDown();
        assertTrue(endGate.await(10, TimeUnit.SECONDS));
        executor.shutdown();

        assertEquals(2, okCount.get(), "Both webhooks must return 200 OK");

        // Wallet credited strictly ONCE: 20 + 1000 = 1020.00
        BigDecimal balance = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class, orgId
        );
        assertEquals(new BigDecimal("1020.00"), balance, "Wallet must be credited exactly once across different webhook deliveries");

        // Exactly one ledger TOP_UP record
        Integer topUpCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM wallet_transactions WHERE organization_id = ? AND type = 'TOP_UP' AND reference_id = ?",
                Integer.class, orgId, paymentId
        );
        assertEquals(1, topUpCount, "Ledger must have exactly 1 record for this payment");
    }

    @Test
    @DisplayName("Batch settlement: failure during batch settlement rolls back wallet balance changes")
    void testBatchSettlementRollbackOnFailure() {
        UUID orgId = createTestOrganization("Batch Rollback Org", "batch-rb-" + UUID.randomUUID());
        initializeWallet(orgId, new BigDecimal("400.00"), BigDecimal.ZERO);

        UUID templateId = UUID.randomUUID();
        adminJdbcTemplate.update("INSERT INTO templates (id, organization_id, name) VALUES (?, ?, 'Batch Tpl 2')", templateId, orgId);
        UUID versionId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO template_versions (id, organization_id, template_id, version_number, background_file_url, background_type, page_width, page_height, orientation, layout_json) " +
                "VALUES (?, ?, ?, 1, 'https://example.com/bg.pdf', 'PDF', 842, 595, 'LANDSCAPE', '{\"elements\":[]}'::jsonb)",
                versionId, orgId, templateId
        );

        UUID batchId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO batch_jobs (id, organization_id, template_version_id, status, total_records, processed_records, successful_records, failed_records, credits_reserved, credits_charged) " +
                "VALUES (?, ?, ?, 'PROCESSING', 100, 100, 80, 20, 100.00, 0.00)",
                batchId, orgId, versionId
        );

        walletService.reserveCredits(orgId, new BigDecimal("100.00"), batchId);

        // Inject simulated failure during settleBatch
        walletService.setTestHook(checkpoint -> {
            if ("AFTER_WALLET_UPDATE_BEFORE_LEDGER".equals(checkpoint)) {
                throw new RuntimeException("Simulated crash during batch settlement");
            }
        });

        try {
            assertThrows(RuntimeException.class, () ->
                    walletService.settleBatch(orgId, batchId, new BigDecimal("80.00"), new BigDecimal("20.00"))
            );

            // Verify wallet balances rolled back
            BigDecimal available = adminJdbcTemplate.queryForObject(
                    "SELECT available_balance FROM wallets WHERE organization_id = ?",
                    BigDecimal.class, orgId
            );
            BigDecimal reserved = adminJdbcTemplate.queryForObject(
                    "SELECT reserved_balance FROM wallets WHERE organization_id = ?",
                    BigDecimal.class, orgId
            );
            assertEquals(new BigDecimal("300.00"), available, "Available balance must roll back to reserved state");
            assertEquals(new BigDecimal("100.00"), reserved, "Reserved balance must remain 100.00");

            BigDecimal charged = adminJdbcTemplate.queryForObject(
                    "SELECT credits_charged FROM batch_jobs WHERE id = ?",
                    BigDecimal.class, batchId
            );
            assertEquals(new BigDecimal("0.00"), charged);
        } finally {
            walletService.setTestHook(null);
        }

        // Retry settlement without fault -> succeeds
        walletService.settleBatch(orgId, batchId, new BigDecimal("80.00"), new BigDecimal("20.00"));

        BigDecimal finalAvail = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class, orgId
        );
        BigDecimal finalRes = adminJdbcTemplate.queryForObject(
                "SELECT reserved_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class, orgId
        );
        assertEquals(new BigDecimal("320.00"), finalAvail, "300 + 20 refund = 320.00");
        assertEquals(new BigDecimal("0.00"), finalRes);
    }
}
