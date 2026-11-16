package com.certgen.v2.security;

import org.apache.commons.codec.binary.Hex;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

import java.util.Arrays;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validates critical production secrets and encryption keys before application startup.
 * Implements EnvironmentPostProcessor to fail fast before ApplicationContext initialization
 * and before the web server begins accepting requests.
 *
 * IMPORTANT NOTE ON CRYPTOGRAPHIC SECRET QUALITY:
 * The validation checks herein enforce format, minimum decoded length, and heuristic detection
 * of common weak configurations (such as known default keys, placeholder strings, low byte diversity,
 * sequential bytes, and periodic repeating patterns).
 *
 * These checks are HEURISTIC WEAK-KEY FILTERS; they do NOT mathematically measure or certify
 * 256 bits of cryptographic entropy, nor do they prove cryptographic randomness. For example,
 * human-authored dictionary phrases or structured text can satisfy length and diversity heuristics
 * while lacking true entropy.
 *
 * RECOMMENDED SECRET GENERATION:
 * Production secrets MUST be generated using a Cryptographically Secure Pseudo-Random Number
 * Generator (CSPRNG)—such as Java's SecureRandom, OpenSSL ('openssl rand -base64 32'), or a
 * Hardware Security Module (HSM)—and NEVER manually composed phrases or dictionary words.
 */
public class ProductionSecurityValidator implements EnvironmentPostProcessor, Ordered {

    private static final Logger log = LoggerFactory.getLogger(ProductionSecurityValidator.class);

    private static final Pattern HEX_64_PATTERN = Pattern.compile("^[0-9a-fA-F]{64}$");

    public static final Set<String> PRODUCTION_PROFILES = Set.of(
            "prod",
            "production",
            "staging"
    );

    public static final String DEFAULT_INSECURE_JWT =
            "supersecretjwtkeythatisatleast256bitslongforhs256signatureverification1234";

    public static final String DEFAULT_INSECURE_HMAC =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private static final Set<String> KNOWN_INSECURE_PLACEHOLDERS = Set.of(
            DEFAULT_INSECURE_JWT.toLowerCase(Locale.ROOT),
            DEFAULT_INSECURE_HMAC.toLowerCase(Locale.ROOT),
            "changeme",
            "change_me",
            "change-me",
            "placeholder",
            "your-secret-here",
            "your-secret-key-here",
            "default-secret",
            "password123",
            "secret123456"
    );

    private final Environment environment;
    private final String jwtSecret;
    private final String hmacSecret;

    public ProductionSecurityValidator() {
        this.environment = null;
        this.jwtSecret = null;
        this.hmacSecret = null;
    }

    public ProductionSecurityValidator(Environment environment, String jwtSecret) {
        this(environment, jwtSecret, null);
    }

    public ProductionSecurityValidator(Environment environment, String jwtSecret, String hmacSecret) {
        this.environment = environment;
        this.jwtSecret = jwtSecret;
        this.hmacSecret = hmacSecret;
    }

    @Override
    public int getOrder() {
        // Run after ConfigDataEnvironmentPostProcessor so all configuration properties are loaded
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        validateEnvironment(environment);
    }

    /**
     * Validates configuration from the provided Environment.
     * Executes during the environment-prepared phase prior to ApplicationContext creation.
     */
    public void validateEnvironment(Environment environment) {
        if (isTestProfile(environment)) {
            log.info("Test profile active: skipping strict production secret enforcement.");
            return;
        }

        String resolvedJwt = environment.getProperty("app.jwt.secret");
        String resolvedHmac = environment.getProperty("app.tenant-hmac-secret");

        validateJwtSecret(resolvedJwt);
        validateTenantHmacSecret(resolvedHmac);

        log.info("Production security secrets validated successfully.");
    }

    /**
     * Method for programmatic and unit test invocations.
     */
    public void validateSecurityConfiguration() {
        if (this.environment != null && isTestProfile(this.environment)) {
            log.info("Test profile active: skipping strict production secret enforcement.");
            return;
        }

        validateJwtSecret(this.jwtSecret);
        if (this.hmacSecret != null) {
            validateTenantHmacSecret(this.hmacSecret);
        }

        log.info("Production security secrets validated successfully.");
    }

    /**
     * Determines whether the test profile bypass is permitted.
     *
     * Invariant: Production-grade profiles (prod, production, staging) ALWAYS take
     * absolute precedence over the test profile. If any production-grade profile is active,
     * strict secret validation is mandatory and test bypass is forbidden.
     *
     * If no profile is explicitly configured (default profile), strict validation executes.
     *
     * @param environment Spring Environment containing active profiles
     * @return true ONLY if 'test' profile is active AND NO production-grade profile is active.
     */
    public static boolean isTestProfile(Environment environment) {
        if (environment == null) {
            return false;
        }

        // 1. Production-grade profiles take absolute precedence over test profile.
        // If any production profile is present, strict validation MUST execute.
        for (String prodProfile : PRODUCTION_PROFILES) {
            try {
                if (environment.acceptsProfiles(Profiles.of(prodProfile))) {
                    return false;
                }
            } catch (Exception ignored) {
            }
        }

        String[] activeProfiles = environment.getActiveProfiles();
        for (String profile : activeProfiles) {
            if (profile != null && PRODUCTION_PROFILES.contains(profile.trim().toLowerCase(Locale.ROOT))) {
                return false;
            }
        }

        // 2. Test bypass is permitted ONLY if 'test' is explicitly active.
        boolean hasTestProfile = false;
        try {
            if (environment.acceptsProfiles(Profiles.of("test"))) {
                hasTestProfile = true;
            }
        } catch (Exception ignored) {
        }

        if (!hasTestProfile) {
            for (String profile : activeProfiles) {
                if (profile != null && "test".equalsIgnoreCase(profile.trim())) {
                    hasTestProfile = true;
                    break;
                }
            }
        }

        return hasTestProfile;
    }

    public static void validateJwtSecret(String jwtSecret) {
        if (jwtSecret == null || jwtSecret.isBlank()) {
            throw new IllegalStateException("CRITICAL SECURITY CONFIGURATION ERROR: app.jwt.secret must be provided in production.");
        }

        String trimmed = jwtSecret.trim();

        // Check against known default/insecure placeholders
        String lower = trimmed.toLowerCase(Locale.ROOT);
        for (String placeholder : KNOWN_INSECURE_PLACEHOLDERS) {
            if (lower.equals(placeholder) || lower.contains("changeme") || lower.contains("placeholder")
                    || lower.equals(DEFAULT_INSECURE_JWT.toLowerCase(Locale.ROOT))) {
                throw new IllegalStateException("CRITICAL SECURITY CONFIGURATION ERROR: app.jwt.secret cannot use default, placeholder, or insecure values.");
            }
        }

        // Validate Base64 encoding
        byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(trimmed);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("CRITICAL SECURITY CONFIGURATION ERROR: app.jwt.secret must be a valid Base64-encoded secret.");
        }

        // Validate decoded length (minimum 32 bytes / 256 bits)
        if (decoded.length < 32) {
            throw new IllegalStateException("CRITICAL SECURITY CONFIGURATION ERROR: Decoded app.jwt.secret must contain at least 32 bytes (256 bits). Found: " + decoded.length + " bytes.");
        }

        // Heuristic filters: reject weak, repetitive, low-diversity decoded secrets
        if (isPeriodic(decoded) || isSequential(decoded) || hasLowDiversity(decoded, 8)) {
            throw new IllegalStateException("CRITICAL SECURITY CONFIGURATION ERROR: app.jwt.secret is weak, repetitive, or has low byte diversity.");
        }
    }

    public static void validateTenantHmacSecret(String hmacSecret) {
        if (hmacSecret == null || hmacSecret.isBlank()) {
            throw new IllegalStateException("CRITICAL SECURITY CONFIGURATION ERROR: app.tenant-hmac-secret must be provided in production.");
        }

        String trimmed = hmacSecret.trim();

        // Length and format check: exactly 64 hexadecimal characters (32 bytes)
        if (trimmed.length() != 64) {
            throw new IllegalStateException("CRITICAL SECURITY CONFIGURATION ERROR: app.tenant-hmac-secret must be exactly 64 hexadecimal characters (32 bytes). Found length: " + trimmed.length());
        }

        if (!HEX_64_PATTERN.matcher(trimmed).matches()) {
            throw new IllegalStateException("CRITICAL SECURITY CONFIGURATION ERROR: app.tenant-hmac-secret must contain only valid hexadecimal characters.");
        }

        // Check against known defaults/placeholders
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.equals(DEFAULT_INSECURE_HMAC.toLowerCase(Locale.ROOT))) {
            throw new IllegalStateException("CRITICAL SECURITY CONFIGURATION ERROR: app.tenant-hmac-secret cannot use the default test HMAC secret in production.");
        }

        for (String placeholder : KNOWN_INSECURE_PLACEHOLDERS) {
            if (lower.contains(placeholder)) {
                throw new IllegalStateException("CRITICAL SECURITY CONFIGURATION ERROR: app.tenant-hmac-secret cannot contain placeholder or default values.");
            }
        }

        byte[] decoded;
        try {
            decoded = Hex.decodeHex(trimmed.toCharArray());
        } catch (Exception e) {
            throw new IllegalStateException("CRITICAL SECURITY CONFIGURATION ERROR: Failed to decode app.tenant-hmac-secret as hexadecimal bytes.");
        }

        if (decoded.length != 32) {
            throw new IllegalStateException("CRITICAL SECURITY CONFIGURATION ERROR: Decoded app.tenant-hmac-secret must be exactly 32 bytes. Found: " + decoded.length);
        }

        // Heuristic filters: reject weak, repetitive, low-diversity decoded HMAC keys
        if (isPeriodic(decoded) || isSequential(decoded) || hasLowDiversity(decoded, 8)) {
            throw new IllegalStateException("CRITICAL SECURITY CONFIGURATION ERROR: app.tenant-hmac-secret is weak, repetitive, or has low byte diversity.");
        }
    }

    private static boolean isPeriodic(byte[] data) {
        if (data == null || data.length < 8) {
            return false;
        }
        int[] candidatePeriods = {1, 2, 4, 8, 16};
        for (int p : candidatePeriods) {
            if (p < data.length) {
                boolean matches = true;
                for (int i = p; i < data.length; i++) {
                    if (data[i] != data[i - p]) {
                        matches = false;
                        break;
                    }
                }
                if (matches) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isSequential(byte[] data) {
        if (data == null || data.length < 8) {
            return false;
        }
        boolean inc = true;
        boolean dec = true;
        for (int i = 1; i < data.length; i++) {
            if (data[i] != (byte) (data[i - 1] + 1)) inc = false;
            if (data[i] != (byte) (data[i - 1] - 1)) dec = false;
            if (!inc && !dec) break;
        }
        return inc || dec;
    }

    private static boolean hasLowDiversity(byte[] data, int minUnique) {
        if (data == null || data.length == 0) {
            return true;
        }
        Set<Byte> unique = new HashSet<>();
        for (byte b : data) {
            unique.add(b);
        }
        return unique.size() < minUnique;
    }
}
