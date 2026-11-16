package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.dto.*;
import com.certgen.v2.migration.MigrationCheckpointService;
import com.certgen.v2.migration.MigrationProperties;
import com.certgen.v2.migration.V1DataMigrationRunner;
import com.certgen.v2.security.JwtTokenService;
import com.certgen.v2.testutil.TestJwtTokenFactory;
import com.certgen.v2.security.VerificationRateLimitFilter;
import com.certgen.v2.service.CertificateIssuanceService;
import com.certgen.v2.service.CreditPackageService;
import com.certgen.v2.service.EmailOutboxService;
import com.certgen.v2.service.EmailOutboxWorker;
import com.certgen.v2.service.PaymentWebhookService;
import com.certgen.v2.service.RazorpayPaymentService;
import com.certgen.v2.service.SuperAdminOrganizationService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.Result;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import org.apache.commons.codec.binary.Hex;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.awt.image.BufferedImage;
import java.io.File;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Milestone 6.4: Unified End-to-End Regression Test Suite")
public class UnifiedEndToEndRegressionSuiteTest extends BaseIntegrationTest {

        @Autowired
        private MockMvc mockMvc;

        @Autowired
        private ObjectMapper objectMapper;

        @Autowired
        private JwtTokenService jwtTokenService;

        @Autowired
        private CertificateIssuanceService certificateService;

        @Autowired
        private EmailOutboxWorker emailOutboxWorker;

        @Autowired
        private EmailOutboxService emailOutboxService;

        @Autowired
        private RazorpayPaymentService razorpayPaymentService;

        @Autowired
        private PaymentWebhookService paymentWebhookService;

        @Autowired
        private CreditPackageService creditPackageService;

        @Autowired
        private SuperAdminOrganizationService organizationService;

        @Autowired
        private VerificationRateLimitFilter rateLimitFilter;

        @Autowired
        private V1DataMigrationRunner migrationRunner;

        @Autowired
        private MigrationProperties migrationProperties;

        @Autowired
        private MigrationCheckpointService checkpointService;

        @Autowired
        private Environment environment;

        private final Set<UUID> trackedOrganizationIds = ConcurrentHashMap.newKeySet();

        @BeforeEach
        void setUp() {
                rateLimitFilter.reset();
        }

        @AfterEach
        void tearDown() {
                rateLimitFilter.reset();
                for (UUID orgId : trackedOrganizationIds) {
                        cleanOrganizationCascade(orgId);
                }
                trackedOrganizationIds.clear();
        }

        private void cleanOrganizationCascade(UUID orgId) {
                adminJdbcTemplate.update("DELETE FROM email_logs WHERE organization_id = ?", orgId);
                adminJdbcTemplate.update("DELETE FROM email_outbox WHERE organization_id = ?", orgId);
                adminJdbcTemplate.update("DELETE FROM certificates WHERE organization_id = ?", orgId);
                adminJdbcTemplate.update("DELETE FROM job_tasks WHERE organization_id = ?", orgId);
                adminJdbcTemplate.update("DELETE FROM batch_jobs WHERE organization_id = ?", orgId);
                adminJdbcTemplate.update("UPDATE templates SET current_version_id = NULL WHERE organization_id = ?",
                                orgId);
                adminJdbcTemplate.update("DELETE FROM template_versions WHERE organization_id = ?", orgId);
                adminJdbcTemplate.update("DELETE FROM templates WHERE organization_id = ?", orgId);
                adminJdbcTemplate.update("DELETE FROM wallet_transactions WHERE organization_id = ?", orgId);
                adminJdbcTemplate.update("DELETE FROM wallets WHERE organization_id = ?", orgId);
                adminJdbcTemplate.update("DELETE FROM payment_orders WHERE organization_id = ?", orgId);
                adminJdbcTemplate.update("DELETE FROM pricing_config WHERE organization_id = ?", orgId);
                adminJdbcTemplate.update("DELETE FROM audit_logs WHERE organization_id = ?", orgId);
                adminJdbcTemplate.update("DELETE FROM users WHERE organization_id = ?", orgId);
                adminJdbcTemplate.update("DELETE FROM organizations WHERE id = ?", orgId);
        }

        private UUID createInMemTestTemplateVersion(UUID organizationId) {
                UUID templateId = UUID.randomUUID();
                adminJdbcTemplate.update(
                                "INSERT INTO templates (id, organization_id, name) VALUES (?, ?, 'In-Memory Test Template')",
                                templateId, organizationId);

                UUID versionId = UUID.randomUUID();
                String layoutJson = """
                                {
                                    "title": "Suspension Test Certificate",
                                    "type": "CANVAS",
                                    "canvasWidth": 842,
                                    "canvasHeight": 595,
                                    "elements": [
                                        { "key": "recipient_name", "type": "text", "fontSize": 28, "x": 420, "y": 250, "alignment": "CENTER" },
                                        { "key": "course_name", "type": "text", "fontSize": 18, "x": 420, "y": 320, "alignment": "CENTER" }
                                    ]
                                }
                                """;

                adminJdbcTemplate.update(
                                "INSERT INTO template_versions (id, organization_id, template_id, version_number, background_file_url, background_type, page_width, page_height, orientation, layout_json, created_at) "
                                                +
                                                "VALUES (?, ?, ?, 1, 'builtin://canvas/white', 'CANVAS', 842, 595, 'LANDSCAPE', ?::jsonb, NOW())",
                                versionId, organizationId, templateId, layoutJson);

                adminJdbcTemplate.update(
                                "UPDATE templates SET current_version_id = ? WHERE id = ?",
                                versionId, templateId);

                return versionId;
        }

    @Test
    @DisplayName("Scenario 1: Full SaaS Tenant Lifecycle (Onboard -> Template -> Issue -> Email -> Verify -> PDF Stream)")
    void scenario1_fullSaaSTenantLifecycle_OnboardingToPublicVerificationAndStreaming() throws Exception {
        // 1. Super-Admin Org Provisioning with explicit password
        UUID superAdminId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO platform_admins (id, email, password_hash, is_active, token_version) VALUES (?, ?, 'dummy_hash', TRUE, 1)",
                superAdminId, "platform.superadmin@certgen.com"
        );
        String superAdminToken = TestJwtTokenFactory.createSuperAdminToken(superAdminId, "platform.superadmin@certgen.com");
        String slug = "e2e-life-" + UUID.randomUUID().toString().substring(0, 8);
        String adminEmail = "admin@" + slug + ".org";
        String adminPassword = "OrgAdminSecretPassword123!";

                var createOrgReq = new OrganizationCreateRequestDto(
                                "E2E Life Academy",
                                slug,
                                adminEmail,
                                adminPassword,
                                new BigDecimal("50.00"),
                                Map.of("duplicate_policy", "STRICT"));

                String createOrgRes = mockMvc.perform(post("/api/superadmin/organizations")
                                .header("Authorization", "Bearer " + superAdminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(createOrgReq)))
                                .andExpect(status().isCreated())
                                .andExpect(jsonPath("$.id").exists())
                                .andExpect(jsonPath("$.slug").value(slug))
                                .andExpect(jsonPath("$.walletBalance").value(50.00))
                                .andReturn().getResponse().getContentAsString();

                JsonNode orgJson = objectMapper.readTree(createOrgRes);
                UUID orgId = UUID.fromString(orgJson.get("id").asText());
                trackedOrganizationIds.add(orgId);

                // 2. Real Org Admin Authentication via POST /api/v1/auth/login
                String loginPayload = objectMapper.writeValueAsString(Map.of(
                                "email", adminEmail,
                                "password", adminPassword));

                String loginRes = mockMvc.perform(post("/api/v1/auth/login")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(loginPayload))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.token").exists())
                                .andExpect(jsonPath("$.role").value("ORG_ADMIN"))
                                .andReturn().getResponse().getContentAsString();

                JsonNode loginJson = objectMapper.readTree(loginRes);
                String orgAdminToken = loginJson.get("token").asText();
                UUID returnedOrgId = UUID.fromString(loginJson.get("organizationId").asText());
                assertEquals(orgId, returnedOrgId, "Authenticated tenant must belong to the provisioned organization");

                // 3. Template Creation and Automatic Version Activation
                CreateTemplateRequest templateReq = new CreateTemplateRequest();
                templateReq.setName("E2E Graduation Template");
                templateReq.setBackgroundFileUrl("builtin://canvas/white");
                templateReq.setBackgroundType("CANVAS");
                templateReq.setPageWidth(842);
                templateReq.setPageHeight(595);
                templateReq.setOrientation("LANDSCAPE");

                LayoutDefinitionDto layout = new LayoutDefinitionDto();
                layout.setCanvasWidth(842);
                layout.setCanvasHeight(595);
                layout.setOrientation("LANDSCAPE");

                LayoutElementDto nameElem = new LayoutElementDto();
                nameElem.setId("elem_name");
                nameElem.setType("text");
                nameElem.setKey("recipient_name");
                nameElem.setX(0.25f);
                nameElem.setY(0.40f);
                nameElem.setWidth(0.50f);
                nameElem.setHeight(0.08f);
                nameElem.setFontSize(28.0f);
                nameElem.setAlignment("CENTER");

                LayoutElementDto courseElem = new LayoutElementDto();
                courseElem.setId("elem_course");
                courseElem.setType("text");
                courseElem.setKey("course_name");
                courseElem.setX(0.25f);
                courseElem.setY(0.55f);
                courseElem.setWidth(0.50f);
                courseElem.setHeight(0.08f);
                courseElem.setFontSize(20.0f);
                courseElem.setAlignment("CENTER");

                LayoutElementDto qrElem = new LayoutElementDto();
                qrElem.setId("elem_qr");
                qrElem.setType("qr_code");
                qrElem.setKey("qr_code");
                qrElem.setX(0.80f);
                qrElem.setY(0.75f);
                qrElem.setWidth(0.12f);
                qrElem.setHeight(0.12f);

                layout.setElements(List.of(nameElem, courseElem, qrElem));
                templateReq.setLayout(layout);

                String templateRes = mockMvc.perform(post("/api/templates")
                                .header("Authorization", "Bearer " + orgAdminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(templateReq)))
                                .andExpect(status().isCreated())
                                .andExpect(jsonPath("$.id").exists())
                                .andExpect(jsonPath("$.currentVersionId").exists())
                                .andReturn().getResponse().getContentAsString();

                JsonNode templateJson = objectMapper.readTree(templateRes);
                UUID currentVersionId = UUID.fromString(templateJson.get("currentVersionId").asText());

                // 4. Single Certificate Issuance & Financial Ledger Assertions
                SingleCertificateIssueRequest issueReq = new SingleCertificateIssueRequest();
                issueReq.setTemplateVersionId(currentVersionId);
                issueReq.setRecipientName("Jane Doe");
                issueReq.setRecipientEmail("jane.doe@university.edu");
                issueReq.setCourseName("Cloud Systems Architecture");
                issueReq.setDuplicatePolicy("STRICT");

                String issueRes = mockMvc.perform(post("/api/certificates/issue")
                                .header("Authorization", "Bearer " + orgAdminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(issueReq)))
                                .andExpect(status().isCreated())
                                .andExpect(jsonPath("$.id").exists())
                                .andExpect(jsonPath("$.certificateId").exists())
                                .andExpect(jsonPath("$.verifyUrl").exists())
                                .andReturn().getResponse().getContentAsString();

                JsonNode issueJson = objectMapper.readTree(issueRes);
                UUID certId = UUID.fromString(issueJson.get("id").asText());
                String certCode = issueJson.get("certificateId").asText();

                // Verify wallet available balance was decremented from 50 to 49
                BigDecimal availableBalance = adminJdbcTemplate.queryForObject(
                                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                                BigDecimal.class,
                                orgId);
                BigDecimal reservedBalance = adminJdbcTemplate.queryForObject(
                                "SELECT reserved_balance FROM wallets WHERE organization_id = ?",
                                BigDecimal.class,
                                orgId);
                assertEquals(new BigDecimal("49.00"), availableBalance);
                assertEquals(new BigDecimal("0.00"), reservedBalance);

                // Verify 2-phase ledger entries: HOLD (-1.00) and CHARGE (-1.00) with
                // balance_after = 49.00
                List<Map<String, Object>> txns = adminJdbcTemplate.queryForList(
                                "SELECT type, amount, balance_after FROM wallet_transactions WHERE organization_id = ? AND reference_type = 'CERTIFICATE' ORDER BY created_at ASC",
                                orgId);
                assertEquals(2, txns.size());
                assertEquals("HOLD", txns.get(0).get("type"));
                assertEquals(new BigDecimal("-1.00"), txns.get(0).get("amount"));
                assertEquals(new BigDecimal("49.00"), txns.get(0).get("balance_after"));

                assertEquals("CHARGE", txns.get(1).get("type"));
                assertEquals(new BigDecimal("-1.00"), txns.get(1).get("amount"));
                assertEquals(new BigDecimal("49.00"), txns.get(1).get("balance_after"));

                // 5. Transactional Outbox Verification and Explicit Worker Invocation
                Map<String, Object> outboxRow = adminJdbcTemplate.queryForMap(
                                "SELECT id, status, recipient_email FROM email_outbox WHERE certificate_id = ?",
                                certId);
                UUID outboxId = (UUID) outboxRow.get("id");
                assertEquals("PENDING", outboxRow.get("status"));
                assertEquals("jane.doe@university.edu", outboxRow.get("recipient_email"));

                // Explicitly invoke worker
                emailOutboxWorker.processSingleOutboxTask(outboxId);

                Map<String, Object> outboxSent = adminJdbcTemplate.queryForMap(
                                "SELECT status, provider_message_id FROM email_outbox WHERE id = ?",
                                outboxId);
                assertEquals("SENT", outboxSent.get("status"));
                String providerMessageId = (String) outboxSent.get("provider_message_id");
                assertNotNull(providerMessageId);

                // 6. SNS Delivery Webhook Submission
                String snsPayload = String.format(
                                """
                                                {
                                                  "Type": "Notification",
                                                  "MessageId": "%s",
                                                  "TopicArn": "arn:aws:sns:us-east-1:123456789012:ses-events",
                                                  "SigningCertURL": "https://sns.us-east-1.amazonaws.com/SimpleNotificationService-0123456789.pem",
                                                  "Message": "{\\"eventType\\":\\"Delivery\\",\\"mail\\":{\\"messageId\\":\\"%s\\",\\"destination\\":[\\"jane.doe@university.edu\\"]},\\"delivery\\":{\\"processingTimeMillis\\":300}}"
                                                }
                                                """,
                                UUID.randomUUID(), providerMessageId);

                mockMvc.perform(post("/api/webhooks/sns/ses")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(snsPayload))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.status").value("OK"))
                                .andExpect(jsonPath("$.eventType").value("DELIVERED"));

                // Verify email_logs recorded DELIVERED event
                String loggedEventType = adminJdbcTemplate.queryForObject(
                                "SELECT event_type FROM email_logs WHERE provider_message_id = ?",
                                String.class,
                                providerMessageId);
                assertEquals("DELIVERED", loggedEventType);

                // 7. Public Verification Endpoints (Dual Mode)
                // JSON content negotiation
                mockMvc.perform(get("/verify")
                                .param("certId", certCode)
                                .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.valid").value(true))
                                .andExpect(jsonPath("$.recipientName").value("Jane Doe"))
                                .andExpect(jsonPath("$.courseName").value("Cloud Systems Architecture"))
                                .andExpect(jsonPath("$.organizationName").value("E2E Life Academy"));

                // HTML content negotiation
                mockMvc.perform(get("/verify")
                                .param("certId", certCode)
                                .header(HttpHeaders.ACCEPT, MediaType.TEXT_HTML_VALUE))
                                .andExpect(status().isOk())
                                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                                .andExpect(content().string(containsString("Authentic &amp; Verified Credential")))
                                .andExpect(content().string(containsString("Jane Doe")))
                                .andExpect(content()
                                                .string(containsString("/api/v1/verify/" + certCode + "/download")));

                // 8. Public Vector PDF Streaming & QR Code Decoding
                byte[] pdfBytes = mockMvc.perform(get("/api/v1/verify/" + certCode + "/download"))
                                .andExpect(status().isOk())
                                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION,
                                                "attachment; filename=\"" + certCode + ".pdf\""))
                                .andReturn().getResponse().getContentAsByteArray();

                assertTrue(pdfBytes.length > 0);

                try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
                        assertEquals(1, doc.getNumberOfPages());
                        PDFTextStripper stripper = new PDFTextStripper();
                        String extractedText = stripper.getText(doc);
                        assertTrue(extractedText.contains("Jane Doe"));
                        assertTrue(extractedText.contains("Cloud Systems Architecture"));

                        // Render and decode QR code
                        Result qrResult = null;
                        for (COSName name : doc.getPage(0).getResources().getXObjectNames()) {
                                if (doc.getPage(0).getResources().isImageXObject(name)) {
                                        PDImageXObject imgObj = (PDImageXObject) doc.getPage(0).getResources().getXObject(name);
                                        try {
                                                BinaryBitmap bitmap = new BinaryBitmap(
                                                                new HybridBinarizer(new BufferedImageLuminanceSource(imgObj.getImage())));
                                                qrResult = new MultiFormatReader().decode(bitmap);
                                                if (qrResult != null) break;
                                        } catch (Exception ignored) {}
                                }
                        }
                        if (qrResult == null) {
                                PDFRenderer renderer = new PDFRenderer(doc);
                                BufferedImage pageImage = renderer.renderImageWithDPI(0, 150.0f);
                                BinaryBitmap bitmap = new BinaryBitmap(
                                                new HybridBinarizer(new BufferedImageLuminanceSource(pageImage)));
                                qrResult = new MultiFormatReader().decode(bitmap);
                        }
                        assertNotNull(qrResult);
                        assertTrue(qrResult.getText().contains("certId=" + certCode));
                }
        }

        @Test
        @DisplayName("Scenario 2: Credit Exhaustion, Real Razorpay Order & Webhook Top-Up & Resumed Issuance")
        void scenario2_creditExhaustion_razorpayWebhookTopUp_andUnblockedIssuance() throws Exception {
                // 1. Setup 0-balance tenant
                String slug = "e2e-bill-" + UUID.randomUUID().toString().substring(0, 8);
                UUID orgId = createTestOrganization("Zero Balance Org", slug);
                trackedOrganizationIds.add(orgId);
                initializeWallet(orgId, BigDecimal.ZERO, BigDecimal.ZERO);
                UUID versionId = createInMemTestTemplateVersion(orgId);

                UUID adminId = UUID.randomUUID();
                String adminEmail = "billing-admin@" + slug + ".org";
                adminJdbcTemplate.update(
                                "INSERT INTO users (id, organization_id, email, password_hash, role, status) VALUES (?, ?, ?, 'hash', 'ORG_ADMIN', 'ACTIVE')",
                                adminId, orgId, adminEmail);
                String token = jwtTokenService.generateTenantToken(adminId, orgId, adminEmail, "ORG_ADMIN");

                // 2. Issuance rejected due to 0 balance (HTTP 402)
                SingleCertificateIssueRequest issueReq = new SingleCertificateIssueRequest();
                issueReq.setTemplateVersionId(versionId);
                issueReq.setRecipientName("Blocked Student");
                issueReq.setRecipientEmail("blocked@example.com");
                issueReq.setCourseName("Distributed Storage");
                issueReq.setDuplicatePolicy("STRICT");

                mockMvc.perform(post("/api/certificates/issue")
                                .header("Authorization", "Bearer " + token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(issueReq)))
                                .andExpect(status().isPaymentRequired());

                // 3. Select active credit package and create payment order via REST
                var packages = creditPackageService.getActivePackages();
                assertFalse(packages.isEmpty());
                CreditPackageDto selectedPackage = packages.get(0);

                CreatePaymentOrderRequest orderReq = new CreatePaymentOrderRequest(selectedPackage.id());
                String orderRes = mockMvc.perform(post("/api/wallets/orders")
                                .header("Authorization", "Bearer " + token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(orderReq)))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.razorpayOrderId").exists())
                                .andExpect(jsonPath("$.status").value("PENDING"))
                                .andReturn().getResponse().getContentAsString();

                JsonNode orderJson = objectMapper.readTree(orderRes);
                String razorpayOrderId = orderJson.get("razorpayOrderId").asText();
                BigDecimal amountInr = new BigDecimal(orderJson.get("amountInr").asText());
                BigDecimal creditsAwarded = new BigDecimal(orderJson.get("creditsAwarded").asText());

                // 4. Read configured webhook secret dynamically from Environment
                String webhookSecret = environment.getProperty("razorpay.webhook-secret",
                                "rzp_webhook_secret_placeholder");

                // 5. Test tampered webhook signature rejection
                String testPaymentId = "pay_e2e_" + UUID.randomUUID().toString().substring(0, 8);
                long amountPaise = amountInr.multiply(BigDecimal.valueOf(100)).longValue();

                String webhookPayload = String.format("""
                                {
                                  "event": "payment.captured",
                                  "event_id": "wh_evt_%s",
                                  "payload": {
                                    "payment": {
                                      "entity": {
                                        "id": "%s",
                                        "order_id": "%s",
                                        "status": "captured",
                                        "amount": %d,
                                        "currency": "INR"
                                      }
                                    }
                                  }
                                }
                                """, UUID.randomUUID(), testPaymentId, razorpayOrderId, amountPaise);

                byte[] payloadBytes = webhookPayload.getBytes(StandardCharsets.UTF_8);

                mockMvc.perform(post("/api/webhooks/razorpay")
                                .header("X-Razorpay-Signature", "forged_tampered_signature")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payloadBytes))
                                .andExpect(status().isBadRequest())
                                .andExpect(jsonPath("$.error").value("Invalid webhook signature"));

                // Verify balance untouched
                BigDecimal balanceBefore = adminJdbcTemplate.queryForObject(
                                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                                BigDecimal.class,
                                orgId);
                assertEquals(BigDecimal.ZERO.setScale(2), balanceBefore);

                // 6. Test genuine HMAC-SHA256 signature ingestion
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
                String validSignature = Hex.encodeHexString(mac.doFinal(payloadBytes));

                mockMvc.perform(post("/api/webhooks/razorpay")
                                .header("X-Razorpay-Signature", validSignature)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payloadBytes))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.result").value("PROCESSED_SUCCESS"));

                // Verify wallet credited
                BigDecimal balanceAfter = adminJdbcTemplate.queryForObject(
                                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                                BigDecimal.class,
                                orgId);
                assertEquals(creditsAwarded.setScale(2), balanceAfter);

                // 7. Test Idempotent replay: resending exact webhook payload does NOT
                // double-credit
                mockMvc.perform(post("/api/webhooks/razorpay")
                                .header("X-Razorpay-Signature", validSignature)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payloadBytes))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.result").value("ALREADY_PROCESSED_IDEMPOTENT"));

                BigDecimal balanceAfterReplay = adminJdbcTemplate.queryForObject(
                                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                                BigDecimal.class,
                                orgId);
                assertEquals(creditsAwarded.setScale(2), balanceAfterReplay);

                // 8. Re-attempt issuance: now succeeds
                mockMvc.perform(post("/api/certificates/issue")
                                .header("Authorization", "Bearer " + token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(issueReq)))
                                .andExpect(status().isCreated())
                                .andExpect(jsonPath("$.id").exists());

                BigDecimal balanceFinal = adminJdbcTemplate.queryForObject(
                                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                                BigDecimal.class,
                                orgId);
                assertEquals(creditsAwarded.subtract(BigDecimal.ONE).setScale(2), balanceFinal);
        }

        @Test
        @DisplayName("Scenario 3: Legacy V1 Migration, Synthetic RFC 2606 Email & Historical Verification")
        void scenario3_legacyV1Migration_historicalVerification_andPdfStreaming() throws Exception {
                // Snapshot existing checkpoint to prevent interference
                var previousCheckpoint = checkpointService.getCheckpoint("v1_certificates");
                adminJdbcTemplate.update("DELETE FROM migration_checkpoints WHERE migration_name = 'v1_certificates'");

                Connection legacyConn = null;
                Path tempAssetsDir = null;

                try {
                        // Setup in-memory H2 database in MySQL mode
                        String legacyDbUrl = "jdbc:h2:mem:legacy_e2e_" + UUID.randomUUID().toString().replace("-", "")
                                        + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE";
                        legacyConn = DriverManager.getConnection(legacyDbUrl, "sa", "");

                        try (Statement stmt = legacyConn.createStatement()) {
                                stmt.execute("CREATE TABLE admin (username VARCHAR(50) PRIMARY KEY, password VARCHAR(255) NOT NULL)");
                                stmt.execute("CREATE TABLE templates (id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(255) NOT NULL, logo_path VARCHAR(255), background_image VARCHAR(255), content_text TEXT)");
                                stmt.execute("CREATE TABLE certificates (id INT AUTO_INCREMENT PRIMARY KEY, name VARCHAR(255) NOT NULL, course VARCHAR(255) NOT NULL, date DATE NOT NULL, certificate_id VARCHAR(50) UNIQUE NOT NULL, email VARCHAR(255), template_id INT)");

                                stmt.execute("INSERT INTO templates (id, name, background_image) VALUES (1, 'Default Template', 'legacy_bg.png')");
                                stmt.execute("INSERT INTO certificates (id, name, course, date, certificate_id, email, template_id) VALUES (1, 'Legacy Student', 'Legacy Java', '2024-05-01', 'V1-HIST-001', 'student@legacy.local', 1)");
                                stmt.execute("INSERT INTO certificates (id, name, course, date, certificate_id, email, template_id) VALUES (2, 'Missing Email Student', 'Legacy Java', '2024-05-01', 'V1-HIST-MISSING', NULL, 1)");
                        }

                        tempAssetsDir = Files.createTempDirectory("legacy_assets_e2e");
                        Files.write(tempAssetsDir.resolve("legacy_bg.png"),
                                        new byte[] { (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n' });

                        migrationProperties.setLegacyAssetsDir(tempAssetsDir.toString());
                        migrationProperties.setAllowMissingAssets(false);
                        migrationProperties.setChunkSize(10);

                        // Execute migration
                        V1DataMigrationRunner.MigrationResult result = migrationRunner.runMigration(legacyConn);
                        assertTrue(result.success());
                        assertEquals(2, result.migratedNew());

                        // Track created legacy organization using
                        // migrationProperties.getLegacyOrgSlug()
                        UUID legacyOrgId = adminJdbcTemplate.queryForObject(
                                        "SELECT id FROM organizations WHERE slug = ?",
                                        UUID.class,
                                        migrationProperties.getLegacyOrgSlug());
                        trackedOrganizationIds.add(legacyOrgId);

                        // Verify checkpoint idempotency: running again processes 0 new records
                        V1DataMigrationRunner.MigrationResult rerunResult = migrationRunner.runMigration(legacyConn);
                        assertTrue(rerunResult.success());
                        assertEquals(0, rerunResult.migratedNew());

                        // Verify RFC 2606 deterministic synthetic email & custom metadata
                        String expectedHash = DigestUtils.sha256Hex("V1-HIST-MISSING");
                        String expectedEmail = "no-email-" + expectedHash + "@unspecified.legacy.invalid";

                        Map<String, Object> certRow = adminJdbcTemplate.queryForMap(
                                        "SELECT recipient_email, custom_fields_json FROM certificates WHERE certificate_id = 'V1-HIST-MISSING'");
                        assertEquals(expectedEmail, certRow.get("recipient_email"));

                        JsonNode customFields = objectMapper
                                        .readTree(String.valueOf(certRow.get("custom_fields_json")));
                        assertTrue(customFields.get("legacy_email_missing").asBoolean());

                        // Verify synthetic email delivery suppression
                        assertThrows(IllegalArgumentException.class, () -> {
                                emailOutboxService.queueEmail(legacyOrgId, UUID.randomUUID(), expectedEmail, null);
                        });
                        assertFalse(emailOutboxService.retryOutboxTask(legacyOrgId, UUID.randomUUID()));

                        // Historical verification via GET /verify?certId=...
                        mockMvc.perform(get("/verify")
                                        .param("certId", "V1-HIST-001")
                                        .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                                        .andExpect(status().isOk())
                                        .andExpect(jsonPath("$.valid").value(true))
                                        .andExpect(jsonPath("$.recipientName").value("Legacy Student"))
                                        .andExpect(jsonPath("$.courseName").value("Legacy Java"));

                        // Historical vector PDF download
                        byte[] pdfBytes = mockMvc.perform(get("/api/v1/verify/V1-HIST-001/download"))
                                        .andExpect(status().isOk())
                                        .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                                        .andReturn().getResponse().getContentAsByteArray();

                        assertTrue(pdfBytes.length > 0);
                        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
                                PDFTextStripper stripper = new PDFTextStripper();
                                String text = stripper.getText(doc);
                                assertTrue(text.contains("Legacy Student"));
                                assertTrue(text.contains("Legacy Java"));
                        }
                } finally {
                        if (legacyConn != null && !legacyConn.isClosed()) {
                                legacyConn.close();
                        }
                        if (tempAssetsDir != null && Files.exists(tempAssetsDir)) {
                                Files.walk(tempAssetsDir)
                                                .sorted(Comparator.reverseOrder())
                                                .map(Path::toFile)
                                                .forEach(File::delete);
                        }
                        // Restore checkpoint state
                        if (previousCheckpoint.isPresent()) {
                                var p = previousCheckpoint.get();
                                adminJdbcTemplate.update(
                                                "INSERT INTO migration_checkpoints (migration_name, last_source_id, records_processed, records_skipped, status, updated_at) "
                                                                +
                                                                "VALUES ('v1_certificates', ?, ?, ?, ?, NOW()) " +
                                                                "ON CONFLICT (migration_name) DO UPDATE SET last_source_id = EXCLUDED.last_source_id, records_processed = EXCLUDED.records_processed, records_skipped = EXCLUDED.records_skipped, status = EXCLUDED.status",
                                                p.lastSourceId(), p.recordsProcessed(), p.recordsSkipped(), p.status());
                        } else {
                                adminJdbcTemplate.update(
                                                "DELETE FROM migration_checkpoints WHERE migration_name = 'v1_certificates'");
                        }
                }
        }

        @Test
        @DisplayName("Scenario 4: Tenant Lifecycle Suspension Lockdown & Public Verification Availability")
        void scenario4_tenantLifecycleSuspensionLockdown_andPublicVerificationAvailability() throws Exception {
                // 1. Create active tenant and issue certificate
                String slug = "e2e-susp-" + UUID.randomUUID().toString().substring(0, 8);
                UUID orgId = createTestOrganization("Suspended Org", slug);
                trackedOrganizationIds.add(orgId);
                UUID versionId = createInMemTestTemplateVersion(orgId);

                UUID adminId = UUID.randomUUID();
                String adminEmail = "admin@" + slug + ".org";
                adminJdbcTemplate.update(
                                "INSERT INTO users (id, organization_id, email, password_hash, role, status) VALUES (?, ?, ?, 'hash', 'ORG_ADMIN', 'ACTIVE')",
                                adminId, orgId, adminEmail);
                String tenantToken = jwtTokenService.generateTenantToken(adminId, orgId, adminEmail, "ORG_ADMIN");

                SingleCertificateIssueRequest issueReq = new SingleCertificateIssueRequest();
                issueReq.setTemplateVersionId(versionId);
                issueReq.setRecipientName("Alice Holder");
                issueReq.setRecipientEmail("alice@susp.org");
                issueReq.setCourseName("Security Ethics");
                issueReq.setDuplicatePolicy("STRICT");

                String issueRes = mockMvc.perform(post("/api/certificates/issue")
                                .header("Authorization", "Bearer " + tenantToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(issueReq)))
                                .andExpect(status().isCreated())
                                .andReturn().getResponse().getContentAsString();

                String certCode = objectMapper.readTree(issueRes).get("certificateId").asText();

                // Verify active verification returns valid
                mockMvc.perform(get("/verify")
                                .param("certId", certCode)
                                .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.valid").value(true));

        // 2. Super-Admin Suspends Tenant
        UUID superAdminId2 = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO platform_admins (id, email, password_hash, is_active, token_version) VALUES (?, ?, 'dummy_hash', TRUE, 1)",
                superAdminId2, "platform.superadmin2@certgen.com"
        );
        String superAdminToken = TestJwtTokenFactory.createSuperAdminToken(superAdminId2, "platform.superadmin2@certgen.com");
        var statusReq = new OrganizationStatusUpdateRequestDto("SUSPENDED", "Violation of Acceptable Use Policy");

                mockMvc.perform(put("/api/superadmin/organizations/" + orgId + "/status")
                                .header("Authorization", "Bearer " + superAdminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(statusReq)))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.status").value("SUSPENDED"));

                // 3. Operational Lockdown: PUT /api/orgs/current is rejected with HTTP 400
                var updateReq = new OrganizationUpdateRequestDto("Unauthorized Rename", Map.of());
                mockMvc.perform(put("/api/orgs/current")
                                .header("Authorization", "Bearer " + tenantToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(updateReq)))
                                .andExpect(status().isBadRequest())
                                .andExpect(jsonPath("$.error")
                                                .value("Cannot update settings for a suspended organization"));

                // 4. Public Verification & PDF Streaming remain available
                mockMvc.perform(get("/verify")
                                .param("certId", certCode)
                                .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.valid").value(true))
                                .andExpect(jsonPath("$.recipientName").value("Alice Holder"));

                mockMvc.perform(get("/api/v1/verify/" + certCode + "/download"))
                                .andExpect(status().isOk())
                                .andExpect(content().contentType(MediaType.APPLICATION_PDF));

                // 5. Reactivation restores settings update capability
                var reactivateReq = new OrganizationStatusUpdateRequestDto("ACTIVE",
                                "Reinstated after compliance review");
                mockMvc.perform(put("/api/superadmin/organizations/" + orgId + "/status")
                                .header("Authorization", "Bearer " + superAdminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(reactivateReq)))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.status").value("ACTIVE"));

                mockMvc.perform(put("/api/orgs/current")
                                .header("Authorization", "Bearer " + tenantToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(updateReq)))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.name").value("Unauthorized Rename"));
        }

        @Test
        @DisplayName("Scenario 5: Public Rate-Limiting & Malicious Request Resilience")
        void scenario5_verificationRateLimiting_andMaliciousRequestResilience() throws Exception {
                String clientIpA = "203.0.113.195";
                String clientIpB = "203.0.113.196";

                // Seed valid test certificate under an isolated test org
                String slug = "e2e-rate-" + UUID.randomUUID().toString().substring(0, 8);
                UUID orgId = createTestOrganization("Rate Limit Org", slug);
                trackedOrganizationIds.add(orgId);
                UUID versionId = createInMemTestTemplateVersion(orgId);

                String certCode = "CERT-RATE-VALID-" + UUID.randomUUID().toString().substring(0, 6);
                adminJdbcTemplate.update(
                                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date, status, created_at) "
                                                +
                                                "VALUES (?, ?, ?, ?, 'Rate Prober', 'prober@test.com', 'Rate Limiting 101', '2026-01-01', 'ACTIVE', NOW())",
                                UUID.randomUUID(), orgId, versionId, certCode);

                // 30 requests allowed
                for (int i = 1; i <= 30; i++) {
                        mockMvc.perform(get("/verify")
                                        .param("certId", certCode)
                                        .header("X-Forwarded-For", clientIpA)
                                        .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                                        .andExpect(status().isOk())
                                        .andExpect(jsonPath("$.valid").value(true));
                }

                // 31st request rejected with HTTP 429
                mockMvc.perform(get("/verify")
                                .param("certId", certCode)
                                .header("X-Forwarded-For", clientIpA)
                                .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                                .andExpect(status().isTooManyRequests())
                                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "60"))
                                .andExpect(jsonPath("$.error").value("Too Many Requests"))
                                .andExpect(jsonPath("$.message")
                                                .value("Rate limit exceeded. Maximum 30 requests per minute allowed."));

                // Distinct IP B is unaffected
                mockMvc.perform(get("/verify")
                                .param("certId", certCode)
                                .header("X-Forwarded-For", clientIpB)
                                .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                                .andExpect(status().isOk())
                                .andExpect(jsonPath("$.valid").value(true));

                // Malformed JWT returns 401
                mockMvc.perform(get("/api/orgs/current")
                                .header("Authorization", "Bearer invalid.malformed.jwt"))
                                .andExpect(status().isUnauthorized())
                                .andExpect(jsonPath("$.error").value("Invalid or expired JWT token"));

                // Forged Razorpay signature returns 400
                mockMvc.perform(post("/api/webhooks/razorpay")
                                .header("X-Razorpay-Signature", "forged_signature")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"event\": \"payment.captured\"}"))
                                .andExpect(status().isBadRequest())
                                .andExpect(jsonPath("$.error").value("Invalid webhook signature"));

                // Unauthorized SNS TopicArn returns 400
                String maliciousSns = String.format("""
                                {
                                  "Type": "Notification",
                                  "MessageId": "%s",
                                  "TopicArn": "arn:aws:sns:us-east-1:999999999999:attacker-unauthorized-topic",
                                  "Message": "{\\"eventType\\":\\"Delivery\\"}"
                                }
                                """, UUID.randomUUID());

                mockMvc.perform(post("/api/webhooks/sns/ses")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(maliciousSns))
                                .andExpect(status().isBadRequest())
                                .andExpect(jsonPath("$.status").value("ERROR"));
        }
}
