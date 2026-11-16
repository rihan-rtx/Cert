package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.security.JwtTokenService;
import com.certgen.v2.security.TotpService;
import com.certgen.v2.testutil.TestJwtTokenFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
@DisplayName("Milestone 6.5: Super Admin Mandatory TOTP MFA & Security Hardening Tests")
public class SuperAdminMfaIntegrationTest extends BaseIntegrationTest {

    private static final String VALID_BASE32_SECRET = "JBSWY3DPEHPK3PXP"; // RFC 4648 compliant Base32 secret

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    @Qualifier("superAdminJdbcTemplate")
    private JdbcTemplate superAdminJdbcTemplate;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtTokenService jwtTokenService;

    @org.springframework.boot.test.context.TestConfiguration
    static class TestClockConfig {
        @org.springframework.context.annotation.Bean
        @org.springframework.context.annotation.Primary
        public Clock testClock() {
            return Clock.fixed(Instant.parse("2026-11-16T10:00:00Z"), ZoneOffset.UTC);
        }
    }

    @Autowired
    private TotpService totpService;

    @Autowired
    @Qualifier("adminLoginRateLimitRegistry")
    private com.certgen.v2.security.AtomicRateLimitRegistry adminLoginRateLimitRegistry;

    @org.junit.jupiter.api.BeforeEach
    void setUp() {
        if (adminLoginRateLimitRegistry != null) {
            adminLoginRateLimitRegistry.reset();
        }
    }

    private UUID createTestAdmin(String email, String mfaSecret) {
        UUID adminId = UUID.randomUUID();
        superAdminJdbcTemplate.update("""
            INSERT INTO platform_admins (id, email, password_hash, mfa_secret, is_active, failed_login_attempts, failed_mfa_attempts, token_version)
            VALUES (?, ?, ?, ?, TRUE, 0, 0, 1)
            """, adminId, email, passwordEncoder.encode("SecureAdminPassword123!"), mfaSecret);
        return adminId;
    }

    /**
     * Deterministically generates an invalid 6-digit TOTP code guaranteed NOT to match
     * any accepted code in the verification window [-1, 0, +1] around the fixed test time-step.
     */
    private String getGuaranteedInvalidTotpCode(String mfaSecret) {
        long currentTimestep = totpService.getCurrentTimestep();

        Set<String> acceptedCodes = new HashSet<>();
        acceptedCodes.add(totpService.generateCode(mfaSecret, currentTimestep - 1));
        acceptedCodes.add(totpService.generateCode(mfaSecret, currentTimestep));
        acceptedCodes.add(totpService.generateCode(mfaSecret, currentTimestep + 1));

        for (int candidate = 0; candidate < 1000; candidate++) {
            String candidateCode = String.format("%06d", candidate);
            if (!acceptedCodes.contains(candidateCode)
                    && totpService.verifyCodeAndGetTimestep(mfaSecret, candidateCode) == null) {
                return candidateCode;
            }
        }

        throw new IllegalStateException("Failed to establish a deterministic invalid TOTP code for the test verification window.");
    }

    @Test
    @DisplayName("First MFA Login: NULL last_totp_timestep permits initial valid TOTP code")
    void testFirstMfaLoginPermitsNullTimestep() throws Exception {
        UUID adminId = createTestAdmin("first-login-" + UUID.randomUUID() + "@certgen.com", VALID_BASE32_SECRET);
        String preAuthToken = jwtTokenService.generatePreAuthToken(adminId, "admin@certgen.com", 1);

        long currentTimestep = totpService.getCurrentTimestep();
        String validCode = totpService.generateCode(VALID_BASE32_SECRET, currentTimestep);

        mockMvc.perform(post("/api/v1/platform-admin/auth/mfa")
                        .header("Authorization", "Bearer " + preAuthToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\": \"" + validCode + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andExpect(jsonPath("$.tokenType").value("Bearer"));

        Map<String, Object> admin = superAdminJdbcTemplate.queryForMap(
                "SELECT last_totp_timestep, failed_mfa_attempts FROM platform_admins WHERE id = ?", adminId);
        assertEquals(currentTimestep, ((Number) admin.get("last_totp_timestep")).longValue());
        assertEquals(0, ((Number) admin.get("failed_mfa_attempts")).intValue());
    }

    @Test
    @DisplayName("Failure Persistence & Lockout: 5 failed MFA attempts trigger 15-minute lockout verified via PostgreSQL clock")
    void testInvalidMfaFailurePersistenceAndLockout() throws Exception {
        UUID adminId = createTestAdmin("mfa-lockout-" + UUID.randomUUID() + "@certgen.com", VALID_BASE32_SECRET);
        String preAuthToken = jwtTokenService.generatePreAuthToken(adminId, "admin@certgen.com", 1);
        String guaranteedInvalidCode = getGuaranteedInvalidTotpCode(VALID_BASE32_SECRET);

        // Attempts 1 through 4: Each commits failure counter despite HTTP 401
        for (int i = 1; i <= 4; i++) {
            mockMvc.perform(post("/api/v1/platform-admin/auth/mfa")
                            .header("Authorization", "Bearer " + preAuthToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"code\": \"" + guaranteedInvalidCode + "\"}"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value(containsString("Invalid MFA Code")))
                    .andExpect(jsonPath("$.remainingAttempts").value(5 - i));

            Integer failures = superAdminJdbcTemplate.queryForObject(
                    "SELECT failed_mfa_attempts FROM platform_admins WHERE id = ?", Integer.class, adminId);
            assertEquals(i, failures, "Failure count must commit to database despite HTTP 401 response");
        }

        // Attempt 5: Triggers lockout (mfa_lockout_until = clock_timestamp() + INTERVAL '15 minutes')
        mockMvc.perform(post("/api/v1/platform-admin/auth/mfa")
                        .header("Authorization", "Bearer " + preAuthToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\": \"" + guaranteedInvalidCode + "\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value(containsString("Account Locked")));

        // PostgreSQL-side assertion: immune to host/container clock skew
        Map<String, Object> row = superAdminJdbcTemplate.queryForMap("""
            SELECT failed_mfa_attempts,
                   (mfa_lockout_until > clock_timestamp() + INTERVAL '14 minutes') AS is_lockout_valid
            FROM platform_admins
            WHERE id = ?
            """, adminId);

        assertEquals(5, ((Number) row.get("failed_mfa_attempts")).intValue());
        assertEquals(Boolean.TRUE, row.get("is_lockout_valid"),
                "mfa_lockout_until must be in the future relative to database clock_timestamp()");

        // 6th attempt: Active lockout must NOT increment failures further
        mockMvc.perform(post("/api/v1/platform-admin/auth/mfa")
                        .header("Authorization", "Bearer " + preAuthToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\": \"" + guaranteedInvalidCode + "\"}"))
                .andExpect(status().isTooManyRequests());

        Integer failuresAfterLocked = superAdminJdbcTemplate.queryForObject(
                "SELECT failed_mfa_attempts FROM platform_admins WHERE id = ?", Integer.class, adminId);
        assertEquals(5, failuresAfterLocked, "Active lockout requests must NOT count as additional failures");
    }

    @Test
    @DisplayName("Expired Lockout Reset: Lockout expiry resets sequence; first invalid code counts as attempt 1")
    void testExpiredLockoutResetsFailureSequence() throws Exception {
        UUID adminId = createTestAdmin("mfa-expired-" + UUID.randomUUID() + "@certgen.com", VALID_BASE32_SECRET);
        String preAuthToken = jwtTokenService.generatePreAuthToken(adminId, "admin@certgen.com", 1);
        String guaranteedInvalidCode = getGuaranteedInvalidTotpCode(VALID_BASE32_SECRET);

        // Simulate an expired lockout in PostgreSQL
        superAdminJdbcTemplate.update("""
            UPDATE platform_admins
            SET failed_mfa_attempts = 5,
                mfa_lockout_until = clock_timestamp() - INTERVAL '1 minute'
            WHERE id = ?
            """, adminId);

        // Attempt after lockout expiry
        mockMvc.perform(post("/api/v1/platform-admin/auth/mfa")
                        .header("Authorization", "Bearer " + preAuthToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\": \"" + guaranteedInvalidCode + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.remainingAttempts").value(4)); // 5 - 1 = 4 remaining

        Map<String, Object> row = superAdminJdbcTemplate.queryForMap(
                "SELECT failed_mfa_attempts, mfa_lockout_until FROM platform_admins WHERE id = ?", adminId);
        assertEquals(1, ((Number) row.get("failed_mfa_attempts")).intValue(), "Expired lockout must reset sequence to 1");
        assertNull(row.get("mfa_lockout_until"), "Lockout timestamp must be cleared on expired attempt");
    }

    @Test
    @DisplayName("Replay Protection: Replaying a used TOTP code does NOT increment failure counter")
    void testReplayDoesNotIncrementFailureCounter() throws Exception {
        UUID adminId = createTestAdmin("mfa-replay-" + UUID.randomUUID() + "@certgen.com", VALID_BASE32_SECRET);
        String preAuthToken = jwtTokenService.generatePreAuthToken(adminId, "admin@certgen.com", 1);

        long currentTimestep = totpService.getCurrentTimestep();
        String validCode = totpService.generateCode(VALID_BASE32_SECRET, currentTimestep);

        // 1. Initial valid login succeeds
        mockMvc.perform(post("/api/v1/platform-admin/auth/mfa")
                        .header("Authorization", "Bearer " + preAuthToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\": \"" + validCode + "\"}"))
                .andExpect(status().isOk());

        // 2. Re-submit the exact same TOTP code
        mockMvc.perform(post("/api/v1/platform-admin/auth/mfa")
                        .header("Authorization", "Bearer " + preAuthToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\": \"" + validCode + "\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("TOTP Code Already Consumed"));

        // Assert failure counter is STILL 0 (replay does not lock out admin)
        Integer failures = superAdminJdbcTemplate.queryForObject(
                "SELECT failed_mfa_attempts FROM platform_admins WHERE id = ?", Integer.class, adminId);
        assertEquals(0, failures, "Replay must NOT increment failed_mfa_attempts to prevent DoS lockout attacks");
    }

    @Test
    @DisplayName("Concurrent Replay Prevention: Exactly 1 thread succeeds on simultaneous submission")
    void testConcurrentReplayAtomicCas() throws Exception {
        UUID adminId = createTestAdmin("mfa-concur-" + UUID.randomUUID() + "@certgen.com", VALID_BASE32_SECRET);
        String preAuthToken = jwtTokenService.generatePreAuthToken(adminId, "admin@certgen.com", 1);

        long currentTimestep = totpService.getCurrentTimestep();
        String validCode = totpService.generateCode(VALID_BASE32_SECRET, currentTimestep);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger replayCount = new AtomicInteger(0);

        List<CompletableFuture<Void>> futures = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            final int idx = i;
            futures.add(CompletableFuture.runAsync(() -> {
                try {
                    var result = mockMvc.perform(post("/api/v1/platform-admin/auth/mfa")
                                    .with(req -> {
                                        req.setRemoteAddr("10.0.1." + idx);
                                        return req;
                                    })
                                    .header("Authorization", "Bearer " + preAuthToken)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("{\"code\": \"" + validCode + "\"}"))
                            .andReturn();
                    if (result.getResponse().getStatus() == 200) {
                        successCount.incrementAndGet();
                    } else if (result.getResponse().getStatus() == 401) {
                        replayCount.incrementAndGet();
                    }
                } catch (Exception ignored) {}
            }));
        }

        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();

        assertEquals(1, successCount.get(), "Exactly one concurrent thread must succeed");
        assertEquals(9, replayCount.get(), "Exactly nine concurrent threads must be rejected as replay");
    }

    @Test
    @DisplayName("Endpoint Authorization: Pre-auth token rejected on /api/superadmin/platform/overview; full token accepted")
    void testPlatformOverviewAuthorization() throws Exception {
        UUID adminId = createTestAdmin("admin-auth-test-" + UUID.randomUUID() + "@certgen.com", VALID_BASE32_SECRET);

        // 1. Pre-auth token (mfa_verified = false)
        String preAuthToken = jwtTokenService.generatePreAuthToken(adminId, "admin@certgen.com", 1);

        mockMvc.perform(get("/api/superadmin/platform/overview")
                        .header("Authorization", "Bearer " + preAuthToken))
                .andExpect(status().isForbidden());

        // 2. Full token minted via TestJwtTokenFactory (mfa_verified = true)
        String fullToken = TestJwtTokenFactory.createSuperAdminToken(adminId, "admin@certgen.com", 1, true);

        mockMvc.perform(get("/api/superadmin/platform/overview")
                        .header("Authorization", "Bearer " + fullToken))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Token Revocation: Stale token_version rejected after revocation")
    void testTokenVersionRevocation() throws Exception {
        UUID adminId = createTestAdmin("admin-revoke-" + UUID.randomUUID() + "@certgen.com", VALID_BASE32_SECRET);
        String v1Token = TestJwtTokenFactory.createSuperAdminToken(adminId, "admin@certgen.com", 1, true);

        // Valid with version 1
        mockMvc.perform(get("/api/superadmin/platform/overview")
                        .header("Authorization", "Bearer " + v1Token))
                .andExpect(status().isOk());

        // Revoke tokens: increments token_version to 2
        mockMvc.perform(post("/api/v1/platform-admin/auth/revoke")
                        .header("Authorization", "Bearer " + v1Token))
                .andExpect(status().isOk());

        // v1Token must now be rejected
        mockMvc.perform(get("/api/superadmin/platform/overview")
                        .header("Authorization", "Bearer " + v1Token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Token revoked or version expired"));

        // v2Token is accepted
        String v2Token = TestJwtTokenFactory.createSuperAdminToken(adminId, "admin@certgen.com", 2, true);
        mockMvc.perform(get("/api/superadmin/platform/overview")
                        .header("Authorization", "Bearer " + v2Token))
                .andExpect(status().isOk());
    }
}
