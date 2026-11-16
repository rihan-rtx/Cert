package com.certgen.v2.security;

import com.certgen.v2.CertGenV2Application;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.mock.env.MockEnvironment;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Milestone 6.5: Production Security Validator & Environment Post-Processor Tests")
public class ProductionSecurityValidatorTest {

    private static final String VALID_BASE64_JWT = "tr8jhx41P03YyswbG91SLKkQtfX8cdE6AhNxNRs5ku8=";
    private static final String VALID_HEX_HMAC = "48b5fb1b5e2c2bac52b17a926f8e897793a45289608b34498ffce4cceda3fccc";

    @Test
    @DisplayName("Valid Secrets: Successfully accepted in production profile")
    void testValidSecretsAcceptedInProduction() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        prodEnv.setProperty("app.jwt.secret", VALID_BASE64_JWT);
        prodEnv.setProperty("app.tenant-hmac-secret", VALID_HEX_HMAC);

        ProductionSecurityValidator validator = new ProductionSecurityValidator();
        assertDoesNotThrow(() -> validator.validateEnvironment(prodEnv));
    }

    @Test
    @DisplayName("Missing JWT Secret: Rejected in production profile")
    void testMissingJwtSecretRejected() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        prodEnv.setProperty("app.tenant-hmac-secret", VALID_HEX_HMAC);

        ProductionSecurityValidator validator = new ProductionSecurityValidator();

        // Null JWT secret
        IllegalStateException exNull = assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(prodEnv));
        assertTrue(exNull.getMessage().contains("app.jwt.secret must be provided in production"));

        // Empty JWT secret
        prodEnv.setProperty("app.jwt.secret", "   ");
        IllegalStateException exBlank = assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(prodEnv));
        assertTrue(exBlank.getMessage().contains("app.jwt.secret must be provided in production"));
    }

    @Test
    @DisplayName("Missing Tenant HMAC Secret: Rejected in production profile")
    void testMissingTenantHmacSecretRejected() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        prodEnv.setProperty("app.jwt.secret", VALID_BASE64_JWT);

        ProductionSecurityValidator validator = new ProductionSecurityValidator();

        // Null HMAC secret
        IllegalStateException exNull = assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(prodEnv));
        assertTrue(exNull.getMessage().contains("app.tenant-hmac-secret must be provided in production"));

        // Empty HMAC secret
        prodEnv.setProperty("app.tenant-hmac-secret", "");
        IllegalStateException exBlank = assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(prodEnv));
        assertTrue(exBlank.getMessage().contains("app.tenant-hmac-secret must be provided in production"));
    }

    @Test
    @DisplayName("Malformed Base64 JWT: Rejected when invalid Base64 characters or format")
    void testMalformedBase64JwtSecretRejected() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        prodEnv.setProperty("app.tenant-hmac-secret", VALID_HEX_HMAC);

        ProductionSecurityValidator validator = new ProductionSecurityValidator();

        prodEnv.setProperty("app.jwt.secret", "not-valid-base64!@#$");
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(prodEnv));
        assertTrue(ex.getMessage().contains("must be a valid Base64-encoded secret"));
    }

    @Test
    @DisplayName("Insufficient Decoded Length: Rejected when decoded JWT key is less than 32 bytes (256 bits)")
    void testInsufficientDecodedLengthJwtSecretRejected() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        prodEnv.setProperty("app.tenant-hmac-secret", VALID_HEX_HMAC);

        ProductionSecurityValidator validator = new ProductionSecurityValidator();

        // 16 bytes encoded to Base64
        byte[] shortBytes = new byte[16];
        for (int i = 0; i < 16; i++) shortBytes[i] = (byte) (i + 1);
        String shortBase64 = Base64.getEncoder().encodeToString(shortBytes);

        prodEnv.setProperty("app.jwt.secret", shortBase64);
        IllegalStateException ex = assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(prodEnv));
        assertTrue(ex.getMessage().contains("must contain at least 32 bytes (256 bits)"));
    }

    @Test
    @DisplayName("Default Secrets: Rejected when using default insecure JWT or HMAC in production")
    void testDefaultSecretsRejected() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        ProductionSecurityValidator validator = new ProductionSecurityValidator();

        // Default JWT
        prodEnv.setProperty("app.jwt.secret", ProductionSecurityValidator.DEFAULT_INSECURE_JWT);
        prodEnv.setProperty("app.tenant-hmac-secret", VALID_HEX_HMAC);
        IllegalStateException exJwt = assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(prodEnv));
        assertTrue(exJwt.getMessage().contains("cannot use default, placeholder, or insecure values"));

        // Default HMAC
        prodEnv.setProperty("app.jwt.secret", VALID_BASE64_JWT);
        prodEnv.setProperty("app.tenant-hmac-secret", ProductionSecurityValidator.DEFAULT_INSECURE_HMAC);
        IllegalStateException exHmac = assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(prodEnv));
        assertTrue(exHmac.getMessage().contains("cannot use the default test HMAC secret in production"));
    }

    @Test
    @DisplayName("Weak and Repetitive Secrets: Rejected when low byte diversity or periodic")
    void testWeakAndRepetitiveSecretsRejected() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        ProductionSecurityValidator validator = new ProductionSecurityValidator();

        // JWT all zeros
        byte[] allZeros = new byte[32];
        prodEnv.setProperty("app.jwt.secret", Base64.getEncoder().encodeToString(allZeros));
        prodEnv.setProperty("app.tenant-hmac-secret", VALID_HEX_HMAC);
        IllegalStateException exZeros = assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(prodEnv));
        assertTrue(exZeros.getMessage().contains("weak, repetitive"));

        // JWT repetitive 4-byte pattern (1,2,3,4 repeated 8 times)
        byte[] repetitive = new byte[32];
        for (int i = 0; i < 32; i++) repetitive[i] = (byte) ((i % 4) + 1);
        prodEnv.setProperty("app.jwt.secret", Base64.getEncoder().encodeToString(repetitive));
        IllegalStateException exRep = assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(prodEnv));
        assertTrue(exRep.getMessage().contains("weak, repetitive"));

        // HMAC all zeros
        prodEnv.setProperty("app.jwt.secret", VALID_BASE64_JWT);
        prodEnv.setProperty("app.tenant-hmac-secret", "0000000000000000000000000000000000000000000000000000000000000000");
        IllegalStateException exHmacZeros = assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(prodEnv));
        assertTrue(exHmacZeros.getMessage().contains("weak, repetitive"));

        // HMAC all 'f's
        prodEnv.setProperty("app.tenant-hmac-secret", "ffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffffff");
        IllegalStateException exHmacFs = assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(prodEnv));
        assertTrue(exHmacFs.getMessage().contains("weak, repetitive"));
    }

    @Test
    @DisplayName("Invalid HMAC Secrets: Rejected when length is not 64 or contains non-hex characters")
    void testInvalidHmacSecretFormatRejected() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");
        prodEnv.setProperty("app.jwt.secret", VALID_BASE64_JWT);

        ProductionSecurityValidator validator = new ProductionSecurityValidator();

        // Too short (63 chars)
        prodEnv.setProperty("app.tenant-hmac-secret", "48b5fb1b5e2c2bac52b17a926f8e897793a45289608b34498ffce4cceda3fcc");
        IllegalStateException exShort = assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(prodEnv));
        assertTrue(exShort.getMessage().contains("must be exactly 64 hexadecimal characters"));

        // Contains non-hex characters ('z')
        prodEnv.setProperty("app.tenant-hmac-secret", "48b5fb1b5e2c2bac52b17a926f8e897793a45289608b34498ffce4cceda3fczz");
        IllegalStateException exNonHex = assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(prodEnv));
        assertTrue(exNonHex.getMessage().contains("must contain only valid hexadecimal characters"));
    }

    @Test
    @DisplayName("Test Profile Bypass: Permits test secrets without throwing when test profile alone is active")
    void testTestProfileBypassesStrictValidation() {
        MockEnvironment testEnv = new MockEnvironment();
        testEnv.setActiveProfiles("test");
        testEnv.setProperty("app.jwt.secret", ProductionSecurityValidator.DEFAULT_INSECURE_JWT);
        testEnv.setProperty("app.tenant-hmac-secret", ProductionSecurityValidator.DEFAULT_INSECURE_HMAC);

        ProductionSecurityValidator validator = new ProductionSecurityValidator();
        assertDoesNotThrow(() -> validator.validateEnvironment(testEnv));
    }

    @Test
    @DisplayName("Profile Precedence: prod,test combination ENFORCES strict validation (test bypass is overridden)")
    void testProfilePrecedence_ProdAndTest_EnforcesStrictValidation() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod", "test");
        env.setProperty("app.jwt.secret", ProductionSecurityValidator.DEFAULT_INSECURE_JWT);
        env.setProperty("app.tenant-hmac-secret", ProductionSecurityValidator.DEFAULT_INSECURE_HMAC);

        ProductionSecurityValidator validator = new ProductionSecurityValidator();
        assertFalse(ProductionSecurityValidator.isTestProfile(env), "prod,test must not be treated as a test-only profile");
        assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(env));
    }

    @Test
    @DisplayName("Profile Precedence: production,test combination ENFORCES strict validation")
    void testProfilePrecedence_ProductionAndTest_EnforcesStrictValidation() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("production", "test");
        env.setProperty("app.jwt.secret", ProductionSecurityValidator.DEFAULT_INSECURE_JWT);
        env.setProperty("app.tenant-hmac-secret", ProductionSecurityValidator.DEFAULT_INSECURE_HMAC);

        ProductionSecurityValidator validator = new ProductionSecurityValidator();
        assertFalse(ProductionSecurityValidator.isTestProfile(env), "production,test must not be treated as a test-only profile");
        assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(env));
    }

    @Test
    @DisplayName("Profile Precedence: staging,test combination ENFORCES strict validation")
    void testProfilePrecedence_StagingAndTest_EnforcesStrictValidation() {
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("staging", "test");
        env.setProperty("app.jwt.secret", ProductionSecurityValidator.DEFAULT_INSECURE_JWT);
        env.setProperty("app.tenant-hmac-secret", ProductionSecurityValidator.DEFAULT_INSECURE_HMAC);

        ProductionSecurityValidator validator = new ProductionSecurityValidator();
        assertFalse(ProductionSecurityValidator.isTestProfile(env), "staging,test must not be treated as a test-only profile");
        assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(env));
    }

    @Test
    @DisplayName("Profile Precedence: Production-grade profiles alone ENFORCE strict validation")
    void testProfilePrecedence_ProductionProfilesAlone_EnforceStrictValidation() {
        ProductionSecurityValidator validator = new ProductionSecurityValidator();

        for (String prodProfile : ProductionSecurityValidator.PRODUCTION_PROFILES) {
            MockEnvironment env = new MockEnvironment();
            env.setActiveProfiles(prodProfile);
            env.setProperty("app.jwt.secret", ProductionSecurityValidator.DEFAULT_INSECURE_JWT);
            env.setProperty("app.tenant-hmac-secret", ProductionSecurityValidator.DEFAULT_INSECURE_HMAC);

            assertFalse(ProductionSecurityValidator.isTestProfile(env), prodProfile + " must require strict validation");
            assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(env));
        }
    }

    @Test
    @DisplayName("Profile Precedence: No explicitly configured profile ENFORCES strict validation")
    void testProfilePrecedence_NoProfileConfigured_EnforcesStrictValidation() {
        MockEnvironment env = new MockEnvironment(); // empty profiles
        env.setProperty("app.jwt.secret", ProductionSecurityValidator.DEFAULT_INSECURE_JWT);
        env.setProperty("app.tenant-hmac-secret", ProductionSecurityValidator.DEFAULT_INSECURE_HMAC);

        ProductionSecurityValidator validator = new ProductionSecurityValidator();
        assertFalse(ProductionSecurityValidator.isTestProfile(env), "Default unconfigured profile must require strict validation");
        assertThrows(IllegalStateException.class, () -> validator.validateEnvironment(env));
    }

    @Test
    @DisplayName("Cryptographic Quality: Demonstrates human dictionary phrases satisfy heuristics without proving entropy")
    void testDictionaryPhrasePassesHeuristicChecksDemonstratingHeuristicLimitation() {
        // A 32-byte human-composed English sentence
        String humanPhrase = "TheQuickBrownFoxJumpsOverTheDog!";
        assertEquals(32, humanPhrase.getBytes(StandardCharsets.UTF_8).length);

        String base64Phrase = Base64.getEncoder().encodeToString(humanPhrase.getBytes(StandardCharsets.UTF_8));

        // Proves that heuristic weak-key checks pass for dictionary phrases
        // This demonstrates why heuristic filters are NOT a substitute for CSPRNG key generation.
        assertDoesNotThrow(() -> ProductionSecurityValidator.validateJwtSecret(base64Phrase));
    }

    @Test
    @DisplayName("Cryptographic Quality: Low diversity in 3-byte and 5-byte repeating cycles is detected and rejected")
    void testOddPeriodRepetitionWithLowDiversityRejected() {
        // 3-byte cycle: 1, 2, 3 repeated across 32 bytes (only 3 unique byte values)
        byte[] cycle3 = new byte[32];
        for (int i = 0; i < 32; i++) {
            cycle3[i] = (byte) ((i % 3) + 1);
        }
        String base64Cycle3 = Base64.getEncoder().encodeToString(cycle3);
        IllegalStateException ex3 = assertThrows(IllegalStateException.class,
                () -> ProductionSecurityValidator.validateJwtSecret(base64Cycle3));
        assertTrue(ex3.getMessage().contains("weak, repetitive"));

        // 5-byte cycle: 1, 2, 3, 4, 5 repeated across 32 bytes (only 5 unique byte values)
        byte[] cycle5 = new byte[32];
        for (int i = 0; i < 32; i++) {
            cycle5[i] = (byte) ((i % 5) + 1);
        }
        String base64Cycle5 = Base64.getEncoder().encodeToString(cycle5);
        IllegalStateException ex5 = assertThrows(IllegalStateException.class,
                () -> ProductionSecurityValidator.validateJwtSecret(base64Cycle5));
        assertTrue(ex5.getMessage().contains("weak, repetitive"));
    }

    @Test
    @DisplayName("Startup Timing: Production startup fails before application accepts requests")
    void testProductionStartupFailsBeforeApplicationAcceptsRequests() {
        SpringApplication app = new SpringApplication(CertGenV2Application.class);
        app.setWebApplicationType(WebApplicationType.NONE);

        assertThrows(Exception.class, () -> app.run(
                "--spring.profiles.active=prod",
                "--app.jwt.secret=" + ProductionSecurityValidator.DEFAULT_INSECURE_JWT,
                "--app.tenant-hmac-secret=" + ProductionSecurityValidator.DEFAULT_INSECURE_HMAC
        ));
    }

    @Test
    @DisplayName("Startup Timing: Multi-profile prod,test startup also FAILS before accepting requests")
    void testMultiProfileStartupFailsBeforeApplicationAcceptsRequests() {
        SpringApplication app = new SpringApplication(CertGenV2Application.class);
        app.setWebApplicationType(WebApplicationType.NONE);

        assertThrows(Exception.class, () -> app.run(
                "--spring.profiles.active=prod,test",
                "--app.jwt.secret=" + ProductionSecurityValidator.DEFAULT_INSECURE_JWT,
                "--app.tenant-hmac-secret=" + ProductionSecurityValidator.DEFAULT_INSECURE_HMAC
        ));
    }
}
