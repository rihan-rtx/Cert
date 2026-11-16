package com.certgen.v2.security;

import org.apache.commons.codec.binary.Base32;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

/**
 * Production TOTP Service implementing RFC 6238 and RFC 4226 standards.
 * Supports configurable Clock injection, monotonic window validation [-1, 0, +1],
 * and cryptographic recovery code generation/hashing.
 */
@Service
public class TotpService {

    public static final int TIME_STEP_SECONDS = 30;
    public static final int CODE_DIGITS = 6;
    private static final int DIGITS_MODULO = 1_000_000;

    private static final String BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
    private static final String RECOVERY_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"; // Excludes 0, 1, I, O

    private final Clock clock;
    private final Base32 base32 = new Base32();
    private final SecureRandom secureRandom = new SecureRandom();

    public TotpService() {
        this(Clock.systemUTC());
    }

    public TotpService(java.util.Optional<Clock> clockOpt) {
        this(clockOpt != null && clockOpt.isPresent() ? clockOpt.get() : Clock.systemUTC());
    }

    public TotpService(Clock clock) {
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public Clock getClock() {
        return clock;
    }

    public long getCurrentTimestep() {
        return clock.millis() / 1000L / TIME_STEP_SECONDS;
    }

    /**
     * Generates a cryptographically random 16-character (80-bit) Base32 secret.
     */
    public String generateSecret() {
        byte[] buffer = new byte[10];
        secureRandom.nextBytes(buffer);
        return base32.encodeToString(buffer).replace("=", "").trim();
    }

    /**
     * Generates the 6-digit TOTP code for the specified time-step using HMAC-SHA1.
     */
    public String generateCode(String base32Secret, long timestep) {
        if (base32Secret == null || base32Secret.isBlank()) {
            throw new IllegalArgumentException("Base32 secret cannot be null or blank");
        }

        byte[] key = base32.decode(base32Secret.trim().toUpperCase());
        byte[] data = ByteBuffer.allocate(8).putLong(timestep).array();

        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(key, "HmacSHA1"));
            byte[] hash = mac.doFinal(data);

            // Dynamic truncation per RFC 4226 §5.4
            int offset = hash[hash.length - 1] & 0x0F;
            int binary = ((hash[offset] & 0x7F) << 24)
                    | ((hash[offset + 1] & 0xFF) << 16)
                    | ((hash[offset + 2] & 0xFF) << 8)
                    | (hash[offset + 3] & 0xFF);

            int otp = binary % DIGITS_MODULO;
            return String.format("%06d", otp);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to compute HMAC-SHA1 for TOTP code", e);
        }
    }

    /**
     * Validates a 6-digit TOTP code across the window [-1, 0, +1] around the current timestep.
     * Returns the exact matched timestep if valid, or null if invalid.
     */
    public Long verifyCodeAndGetTimestep(String base32Secret, String code) {
        if (base32Secret == null || code == null || code.trim().length() != CODE_DIGITS) {
            return null;
        }

        long currentTimestep = getCurrentTimestep();
        long[] window = {currentTimestep, currentTimestep - 1, currentTimestep + 1};

        for (long step : window) {
            try {
                String expected = generateCode(base32Secret, step);
                if (constantTimeEquals(expected, code.trim())) {
                    return step;
                }
            } catch (Exception ignored) {
                // Ignore decoding anomalies for invalid secrets
            }
        }
        return null;
    }

    /**
     * Generates a list of random alphanumeric recovery codes.
     */
    public List<String> generateRecoveryCodes(int count) {
        List<String> codes = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            StringBuilder sb = new StringBuilder(10);
            for (int j = 0; j < 10; j++) {
                sb.append(RECOVERY_CODE_ALPHABET.charAt(secureRandom.nextInt(RECOVERY_CODE_ALPHABET.length())));
            }
            codes.add(sb.toString());
        }
        return codes;
    }

    /**
     * Hashes raw recovery codes using the provided PasswordEncoder for secure persistence.
     */
    public List<String> hashRecoveryCodes(List<String> rawCodes, PasswordEncoder passwordEncoder) {
        List<String> hashed = new ArrayList<>(rawCodes.size());
        for (String raw : rawCodes) {
            hashed.add(passwordEncoder.encode(raw));
        }
        return hashed;
    }

    /**
     * Constant-time comparison to prevent timing side channels.
     */
    private boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) {
            return false;
        }
        int result = 0;
        for (int i = 0; i < a.length(); i++) {
            result |= a.charAt(i) ^ b.charAt(i);
        }
        return result == 0;
    }
}
