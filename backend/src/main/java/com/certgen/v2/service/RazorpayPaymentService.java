package com.certgen.v2.service;

import com.certgen.v2.dto.CreditPackageDto;
import com.certgen.v2.dto.PaymentOrderResponseDto;
import com.certgen.v2.security.TenantContextService;
import com.razorpay.Order;
import com.razorpay.RazorpayClient;
import jakarta.annotation.PostConstruct;
import org.apache.commons.codec.binary.Hex;
import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.UUID;

@Service
public class RazorpayPaymentService {

    private static final Logger log = LoggerFactory.getLogger(RazorpayPaymentService.class);

    private final CreditPackageService creditPackageService;
    private final TenantContextService tenantContextService;
    private final JdbcTemplate jdbcTemplate;
    private final Environment env;
    private final OrganizationLifecycleService organizationLifecycleService;

    private final String keyId;
    private final String keySecret;
    private final String webhookSecret;

    public RazorpayPaymentService(
            CreditPackageService creditPackageService,
            TenantContextService tenantContextService,
            JdbcTemplate jdbcTemplate,
            Environment env,
            @Value("${razorpay.key-id:rzp_test_placeholder}") String keyId,
            @Value("${razorpay.key-secret:rzp_secret_placeholder}") String keySecret,
            @Value("${razorpay.webhook-secret:rzp_webhook_secret_placeholder}") String webhookSecret) {
        this(creditPackageService, tenantContextService, jdbcTemplate, env, keyId, keySecret, webhookSecret, null);
    }

    @Autowired
    public RazorpayPaymentService(
            CreditPackageService creditPackageService,
            TenantContextService tenantContextService,
            JdbcTemplate jdbcTemplate,
            Environment env,
            @Value("${razorpay.key-id:rzp_test_placeholder}") String keyId,
            @Value("${razorpay.key-secret:rzp_secret_placeholder}") String keySecret,
            @Value("${razorpay.webhook-secret:rzp_webhook_secret_placeholder}") String webhookSecret,
            OrganizationLifecycleService organizationLifecycleService) {
        this.creditPackageService = creditPackageService;
        this.tenantContextService = tenantContextService;
        this.jdbcTemplate = jdbcTemplate;
        this.env = env;
        this.keyId = keyId;
        this.keySecret = keySecret;
        this.webhookSecret = webhookSecret;
        this.organizationLifecycleService = organizationLifecycleService;
    }

    @PostConstruct
    public void validateConfiguration() {
        if (isProductionEnvironment()) {
            if (keyId == null || keyId.isBlank() || keyId.contains("placeholder") || keyId.startsWith("rzp_test_")) {
                throw new IllegalStateException("Production environment requires valid live razorpay.key-id, but found placeholder/test key: " + keyId);
            }
            if (keySecret == null || keySecret.isBlank() || keySecret.contains("placeholder")) {
                throw new IllegalStateException("Production environment requires valid live razorpay.key-secret");
            }
            if (webhookSecret == null || webhookSecret.isBlank() || webhookSecret.contains("placeholder")) {
                throw new IllegalStateException("Production environment requires valid live razorpay.webhook-secret");
            }
        }
    }

    public boolean isProductionEnvironment() {
        if (env == null) return false;
        for (String profile : env.getActiveProfiles()) {
            if ("prod".equalsIgnoreCase(profile) || "production".equalsIgnoreCase(profile)) {
                return true;
            }
        }
        return false;
    }

    public String getKeyId() {
        return keyId;
    }

    /**
     * Creates a server-side payment order linked to an organization and credit package.
     */
    @Transactional
    public PaymentOrderResponseDto createPaymentOrder(UUID organizationId, UUID packageId) {
        if (organizationLifecycleService != null) {
            organizationLifecycleService.validateOrganizationActive(organizationId);
        }
        tenantContextService.applyTenantContext(organizationId);

        CreditPackageDto pkg = creditPackageService.getPackage(packageId);
        if (!pkg.isActive()) {
            throw new IllegalArgumentException("Credit package is currently inactive: " + packageId);
        }

        String razorpayOrderId;
        if (keyId != null && !keyId.isBlank() && !keyId.startsWith("rzp_test_placeholder")) {
            try {
                RazorpayClient client = new RazorpayClient(keyId, keySecret);
                JSONObject orderReq = new JSONObject();
                orderReq.put("amount", pkg.priceInr().multiply(new BigDecimal("100")).intValue());
                orderReq.put("currency", "INR");
                orderReq.put("receipt", "rcpt_" + System.currentTimeMillis());

                Order rzpOrder = client.orders.create(orderReq);
                razorpayOrderId = rzpOrder.get("id");
            } catch (Exception e) {
                log.error("Failed to call Razorpay Orders API: {}", e.getMessage());
                throw new RuntimeException("Could not initiate payment order with gateway: " + e.getMessage(), e);
            }
        } else {
            if (isProductionEnvironment()) {
                throw new IllegalStateException("Simulated payment orders are forbidden in production environment");
            }
            // Test/development order generation
            razorpayOrderId = "order_test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
        }

        UUID orderId = UUID.randomUUID();
        String insertSql = "INSERT INTO payment_orders " +
                "(id, organization_id, credit_package_id, razorpay_order_id, amount_inr, credits_awarded, status, created_at) " +
                "VALUES (?, ?, ?, ?, ?, ?, 'PENDING', NOW())";

        jdbcTemplate.update(
                insertSql,
                orderId,
                organizationId,
                packageId,
                razorpayOrderId,
                pkg.priceInr(),
                pkg.credits()
        );

        return new PaymentOrderResponseDto(
                orderId,
                organizationId,
                packageId,
                pkg.name(),
                razorpayOrderId,
                null,
                pkg.priceInr(),
                pkg.credits(),
                "PENDING",
                java.time.Instant.now()
        );
    }

    /**
     * Verifies the client-side checkout signature using HMAC-SHA256 in constant-time.
     */
    public boolean verifyPaymentSignature(String razorpayOrderId, String razorpayPaymentId, String signature) {
        if (razorpayOrderId == null || razorpayPaymentId == null || signature == null) {
            return false;
        }

        try {
            String payload = razorpayOrderId + "|" + razorpayPaymentId;
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(keySecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            String expectedSignature = Hex.encodeHexString(hash);

            return MessageDigest.isEqual(
                    expectedSignature.toLowerCase().getBytes(StandardCharsets.UTF_8),
                    signature.trim().toLowerCase().getBytes(StandardCharsets.UTF_8)
            );
        } catch (Exception e) {
            log.warn("Error calculating Razorpay payment signature: {}", e.getMessage());
            return false;
        }
    }

    /**
     * Verifies the Razorpay webhook signature using the raw payload body.
     */
    public boolean verifyWebhookSignature(byte[] rawBody, String signature) {
        if (rawBody == null || signature == null) {
            return false;
        }

        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(webhookSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal(rawBody);
            String expectedSignature = Hex.encodeHexString(hash);

            return MessageDigest.isEqual(
                    expectedSignature.toLowerCase().getBytes(StandardCharsets.UTF_8),
                    signature.trim().toLowerCase().getBytes(StandardCharsets.UTF_8)
            );
        } catch (Exception e) {
            log.warn("Error calculating Razorpay webhook signature: {}", e.getMessage());
            return false;
        }
    }

    /**
     * Lists purchase payment orders for an organization.
     */
    @Transactional(readOnly = true)
    public List<PaymentOrderResponseDto> listPaymentOrders(UUID organizationId, int limit, int offset) {
        tenantContextService.applyTenantContext(organizationId);

        String sql = "SELECT po.id, po.organization_id, po.credit_package_id, cp.name AS package_name, " +
                "po.razorpay_order_id, po.razorpay_payment_id, po.amount_inr, po.credits_awarded, po.status, po.created_at " +
                "FROM payment_orders po " +
                "JOIN credit_packages cp ON cp.id = po.credit_package_id " +
                "WHERE po.organization_id = ? " +
                "ORDER BY po.created_at DESC LIMIT ? OFFSET ?";

        return jdbcTemplate.query(sql, (rs, rowNum) -> new PaymentOrderResponseDto(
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
        ), organizationId, limit, offset);
    }
}
