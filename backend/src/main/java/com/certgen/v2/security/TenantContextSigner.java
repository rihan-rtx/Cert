package com.certgen.v2.security;

import org.apache.commons.codec.binary.Hex;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Generates cryptographic HMAC-SHA256 signatures for tenant contexts.
 * Verified in PostgreSQL by internal_security.verify_tenant_context().
 */
@Component
public class TenantContextSigner {

    private final String hmacSecretHex;

    public TenantContextSigner(
            @Value("${app.tenant-hmac-secret:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef}") String hmacSecretHex) {
        this.hmacSecretHex = hmacSecretHex;
    }

    public String generateSignature(UUID tenantId) {
        if (tenantId == null) {
            return null;
        }
        try {
            byte[] keyBytes = Hex.decodeHex(hmacSecretHex.toCharArray());
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(keyBytes, "HmacSHA256"));

            // Canonical representation: lower-case, trimmed UTF-8 string bytes matching convert_to(lower(trim(v_tenant_id)), 'UTF8')
            byte[] canonicalBytes = tenantId.toString().toLowerCase().trim().getBytes(StandardCharsets.UTF_8);
            return Hex.encodeHexString(mac.doFinal(canonicalBytes));
        } catch (Exception e) {
            throw new SecurityException("Failed to generate tenant HMAC signature", e);
        }
    }

    public String getHmacSecretHex() {
        return hmacSecretHex;
    }
}

