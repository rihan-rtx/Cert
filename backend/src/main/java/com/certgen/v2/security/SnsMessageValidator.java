package com.certgen.v2.security;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Pattern;

@Component
public class SnsMessageValidator {

    private static final Logger log = LoggerFactory.getLogger(SnsMessageValidator.class);

    private static final Pattern SIGNING_CERT_URL_PATTERN = Pattern.compile(
            "^https://sns\\.[a-zA-Z0-9-]+\\.amazonaws\\.com/.*\\.pem$",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern SUBSCRIBE_URL_PATTERN = Pattern.compile(
            "^https://sns\\.[a-zA-Z0-9-]+\\.amazonaws\\.com/.*$",
            Pattern.CASE_INSENSITIVE
    );

    private final String allowedTopicArn;
    private volatile boolean enforceSignature;
    private final ConcurrentMap<String, X509Certificate> certificateCache = new ConcurrentHashMap<>();
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    public SnsMessageValidator(
            @Value("${app.email.sns.topic-arn:${aws.sns.topic-arn:}}") String allowedTopicArn,
            @Value("${app.email.sns.enforce-signature:true}") boolean enforceSignature) {
        this.allowedTopicArn = (allowedTopicArn != null && !allowedTopicArn.isBlank()) ? allowedTopicArn.trim() : null;
        this.enforceSignature = enforceSignature;
    }

    public record ValidationResult(boolean valid, String reason) {
        public static ValidationResult success() {
            return new ValidationResult(true, null);
        }

        public static ValidationResult failure(String reason) {
            return new ValidationResult(false, reason);
        }
    }

    public ValidationResult validate(JsonNode root) {
        if (root == null || !root.isObject()) {
            return ValidationResult.failure("Invalid JSON payload");
        }

        String type = root.has("Type") ? root.get("Type").asText() : "";
        if (!"Notification".equalsIgnoreCase(type) &&
                !"SubscriptionConfirmation".equalsIgnoreCase(type) &&
                !"UnsubscribeConfirmation".equalsIgnoreCase(type)) {
            return ValidationResult.failure("Unsupported SNS message type: " + type);
        }

        // 1. Topic ARN validation
        String topicArn = root.has("TopicArn") ? root.get("TopicArn").asText() : "";
        if (topicArn.isBlank()) {
            return ValidationResult.failure("Missing TopicArn");
        }

        if (allowedTopicArn != null && !allowedTopicArn.equalsIgnoreCase(topicArn)) {
            log.warn("Rejected SNS message from unauthorized topic: {}. Expected: {}", topicArn, allowedTopicArn);
            return ValidationResult.failure("Unauthorized TopicArn: " + topicArn);
        }

        // 2. SubscribeURL validation for SubscriptionConfirmation
        if ("SubscriptionConfirmation".equalsIgnoreCase(type)) {
            String subscribeUrl = root.has("SubscribeURL") ? root.get("SubscribeURL").asText() : "";
            if (!isValidSubscribeUrl(subscribeUrl)) {
                return ValidationResult.failure("Invalid or untrusted SubscribeURL: " + subscribeUrl);
            }
        }

        if (!enforceSignature) {
            return ValidationResult.success();
        }

        // 3. SigningCertURL validation
        String certUrl = root.has("SigningCertURL") ? root.get("SigningCertURL").asText() : "";
        if (!isValidSigningCertUrl(certUrl)) {
            return ValidationResult.failure("Invalid or untrusted SigningCertURL: " + certUrl);
        }

        // 4. Signature & SignatureVersion validation
        String signatureVersion = root.has("SignatureVersion") ? root.get("SignatureVersion").asText() : "";
        if (!"1".equals(signatureVersion) && !"2".equals(signatureVersion)) {
            return ValidationResult.failure("Unsupported SignatureVersion: " + signatureVersion);
        }

        String signature = root.has("Signature") ? root.get("Signature").asText() : "";
        if (signature.isBlank()) {
            return ValidationResult.failure("Missing Signature");
        }

        try {
            X509Certificate cert = getCertificate(certUrl);
            if (cert == null) {
                return ValidationResult.failure("Could not resolve signing certificate from: " + certUrl);
            }

            String canonicalString = buildCanonicalString(root, type);
            String algorithm = "2".equals(signatureVersion) ? "SHA256withRSA" : "SHA1withRSA";

            Signature sig = Signature.getInstance(algorithm);
            sig.initVerify(cert.getPublicKey());
            sig.update(canonicalString.getBytes(StandardCharsets.UTF_8));

            byte[] decodedSignature = Base64.getDecoder().decode(signature);
            boolean verified = sig.verify(decodedSignature);

            if (!verified) {
                log.warn("SNS cryptographic signature verification failed for MessageId: {}",
                        root.has("MessageId") ? root.get("MessageId").asText() : "unknown");
                return ValidationResult.failure("Cryptographic signature verification failed");
            }

            return ValidationResult.success();
        } catch (Exception ex) {
            log.error("Error during SNS signature validation: {}", ex.getMessage(), ex);
            return ValidationResult.failure("Signature validation error: " + ex.getMessage());
        }
    }

    public boolean isValidSigningCertUrl(String url) {
        if (url == null || url.isBlank()) return false;
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if (host == null || !"https".equalsIgnoreCase(uri.getScheme())) {
                return false;
            }
            if (host.equals("localhost") || host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.")) {
                return false;
            }
            return SIGNING_CERT_URL_PATTERN.matcher(url).matches();
        } catch (Exception e) {
            return false;
        }
    }

    public boolean isValidSubscribeUrl(String url) {
        if (url == null || url.isBlank()) return false;
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            if (host == null || !"https".equalsIgnoreCase(uri.getScheme())) {
                return false;
            }
            if (host.equals("localhost") || host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.")) {
                return false;
            }
            return SUBSCRIBE_URL_PATTERN.matcher(url).matches();
        } catch (Exception e) {
            return false;
        }
    }

    public void registerTestCertificate(String url, X509Certificate cert) {
        certificateCache.put(url, cert);
    }

    public void setEnforceSignature(boolean enforceSignature) {
        this.enforceSignature = enforceSignature;
    }

    public boolean isEnforceSignature() {
        return this.enforceSignature;
    }

    private X509Certificate getCertificate(String certUrl) throws Exception {
        X509Certificate cached = certificateCache.get(certUrl);
        if (cached != null) {
            return cached;
        }

        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(certUrl))
                .timeout(Duration.ofSeconds(10))
                .GET()
                .build();
        HttpResponse<byte[]> response = httpClient.send(req, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Failed to download certificate, HTTP status: " + response.statusCode());
        }

        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        X509Certificate cert = (X509Certificate) cf.generateCertificate(new ByteArrayInputStream(response.body()));
        certificateCache.put(certUrl, cert);
        return cert;
    }

    public static String buildCanonicalString(JsonNode root, String type) {
        StringBuilder sb = new StringBuilder();
        if ("Notification".equalsIgnoreCase(type)) {
            appendField(sb, "Message", root);
            appendField(sb, "MessageId", root);
            if (root.has("Subject") && !root.get("Subject").isNull()) {
                appendField(sb, "Subject", root);
            }
            appendField(sb, "Timestamp", root);
            appendField(sb, "TopicArn", root);
            appendField(sb, "Type", root);
        } else if ("SubscriptionConfirmation".equalsIgnoreCase(type) || "UnsubscribeConfirmation".equalsIgnoreCase(type)) {
            appendField(sb, "Message", root);
            appendField(sb, "MessageId", root);
            appendField(sb, "SubscribeURL", root);
            appendField(sb, "Timestamp", root);
            appendField(sb, "Token", root);
            appendField(sb, "TopicArn", root);
            appendField(sb, "Type", root);
        }
        return sb.toString();
    }

    private static void appendField(StringBuilder sb, String fieldName, JsonNode node) {
        if (node.has(fieldName) && !node.get(fieldName).isNull()) {
            sb.append(fieldName).append("\n");
            sb.append(node.get(fieldName).asText()).append("\n");
        }
    }
}
