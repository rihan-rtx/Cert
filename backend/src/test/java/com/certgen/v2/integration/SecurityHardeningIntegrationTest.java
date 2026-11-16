package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.security.ProductionSecurityValidator;
import com.certgen.v2.testutil.TestJwtTokenFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.core.env.Environment;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
@DisplayName("Milestone 6.5: CORS, Actuator, and Secret Security Hardening Tests")
public class SecurityHardeningIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private Environment environment;

    @Test
    @DisplayName("Public Verification CORS: Universal embedding allowed without credentials")
    void testPublicVerificationCorsPolicy() throws Exception {
        mockMvc.perform(options("/verify")
                        .header("Origin", "https://partner-portal.example.com")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://partner-portal.example.com"));
    }

    @Test
    @DisplayName("Authenticated API CORS: Rejects untrusted origins, permits authorized origins with credentials")
    void testAuthenticatedApiCorsPolicy() throws Exception {
        // 1. Untrusted origin on /api/** has no Access-Control-Allow-Origin
        mockMvc.perform(options("/api/superadmin/platform/overview")
                        .header("Origin", "https://malicious-site.com")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));

        // 2. Trusted origin (localhost) is permitted with Access-Control-Allow-Credentials: true
        mockMvc.perform(options("/api/superadmin/platform/overview")
                        .header("Origin", "http://localhost:3000")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:3000"))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
    }

    @Test
    @DisplayName("Actuator Public Endpoints: /actuator/health and /actuator/info are publicly accessible without authentication")
    void testActuatorPublicEndpoints() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/actuator/info"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Actuator Rejection: Unauthenticated requests to /actuator/metrics rejected with HTTP 401")
    void testActuatorRejectsUnauthenticated() throws Exception {
        mockMvc.perform(get("/actuator/metrics"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Actuator Rejection: Tenant tokens (ORG_ADMIN, ISSUER) rejected with HTTP 403 Forbidden")
    void testActuatorRejectsTenantTokens() throws Exception {
        UUID orgId = UUID.randomUUID();
        String orgAdminToken = TestJwtTokenFactory.createTenantToken(UUID.randomUUID(), orgId, "ORG_ADMIN");
        mockMvc.perform(get("/actuator/metrics")
                        .header("Authorization", "Bearer " + orgAdminToken))
                .andExpect(status().isForbidden());

        String issuerToken = TestJwtTokenFactory.createTenantToken(UUID.randomUUID(), orgId, "ISSUER");
        mockMvc.perform(get("/actuator/metrics")
                        .header("Authorization", "Bearer " + issuerToken))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Actuator Rejection: Stage 1 Pre-auth tokens (mfa_verified = false) rejected with HTTP 403 Forbidden")
    void testActuatorRejectsPreAuthTokens() throws Exception {
        UUID adminId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO platform_admins (id, email, password_hash, is_active, token_version) VALUES (?, ?, 'dummy_hash', TRUE, 1)",
                adminId, "preauth-actuator-" + adminId + "@certgen.com"
        );

        String preAuthToken = TestJwtTokenFactory.createPreAuthToken(adminId, "preauth-actuator-" + adminId + "@certgen.com", 1);
        mockMvc.perform(get("/actuator/metrics")
                        .header("Authorization", "Bearer " + preAuthToken))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Actuator Rejection: Expired Super Admin tokens rejected with HTTP 401 Unauthorized")
    void testActuatorRejectsExpiredTokens() throws Exception {
        UUID adminId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO platform_admins (id, email, password_hash, is_active, token_version) VALUES (?, ?, 'dummy_hash', TRUE, 1)",
                adminId, "expired-actuator-" + adminId + "@certgen.com"
        );

        String expiredToken = TestJwtTokenFactory.createExpiredSuperAdminToken(adminId, "expired-actuator-" + adminId + "@certgen.com");
        mockMvc.perform(get("/actuator/metrics")
                        .header("Authorization", "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Actuator Rejection: Revoked Super Admin tokens (outdated token_version) rejected with HTTP 401")
    void testActuatorRejectsRevokedTokens() throws Exception {
        UUID adminId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO platform_admins (id, email, password_hash, is_active, token_version) VALUES (?, ?, 'dummy_hash', TRUE, 2)",
                adminId, "revoked-actuator-" + adminId + "@certgen.com"
        );

        // Token has version 1, but database is at version 2
        String revokedToken = TestJwtTokenFactory.createSuperAdminToken(adminId, "revoked-actuator-" + adminId + "@certgen.com", 1, true);
        mockMvc.perform(get("/actuator/metrics")
                        .header("Authorization", "Bearer " + revokedToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Actuator Rejection: Inactive Super Admin accounts rejected with HTTP 401 Unauthorized")
    void testActuatorRejectsInactiveSuperAdmin() throws Exception {
        UUID adminId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO platform_admins (id, email, password_hash, is_active, token_version) VALUES (?, ?, 'dummy_hash', FALSE, 1)",
                adminId, "inactive-actuator-" + adminId + "@certgen.com"
        );

        String inactiveToken = TestJwtTokenFactory.createSuperAdminToken(adminId, "inactive-actuator-" + adminId + "@certgen.com", 1, true);
        mockMvc.perform(get("/actuator/metrics")
                        .header("Authorization", "Bearer " + inactiveToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Actuator Rejection: Non-existent Super Admin IDs rejected with HTTP 401 Unauthorized")
    void testActuatorRejectsNonExistentSuperAdminId() throws Exception {
        UUID nonExistentAdminId = UUID.randomUUID(); // Not inserted into platform_admins
        String nonExistentToken = TestJwtTokenFactory.createSuperAdminToken(nonExistentAdminId, "ghost@certgen.com", 1, true);

        mockMvc.perform(get("/actuator/metrics")
                        .header("Authorization", "Bearer " + nonExistentToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Actuator Acceptance: Active Super Admin account with verified MFA permitted with HTTP 200 OK")
    void testActuatorPermitsActiveSuperAdminWithVerifiedMfa() throws Exception {
        UUID adminId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO platform_admins (id, email, password_hash, is_active, token_version) VALUES (?, ?, 'dummy_hash', TRUE, 1)",
                adminId, "active-actuator-" + adminId + "@certgen.com"
        );

        String superAdminToken = TestJwtTokenFactory.createSuperAdminToken(adminId, "active-actuator-" + adminId + "@certgen.com", 1, true);
        mockMvc.perform(get("/actuator/metrics")
                        .header("Authorization", "Bearer " + superAdminToken))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Production Secret Validation: Rejects short or default keys in production profile")
    void testProductionSecretValidation() {
        MockEnvironment prodEnv = new MockEnvironment();
        prodEnv.setActiveProfiles("prod");

        // Fails with short secret
        ProductionSecurityValidator validatorShort = new ProductionSecurityValidator(prodEnv, "short-key");
        assertThrows(IllegalStateException.class, validatorShort::validateSecurityConfiguration);

        // Fails with default test secret in prod
        ProductionSecurityValidator validatorDefault = new ProductionSecurityValidator(
                prodEnv, "supersecretjwtkeythatisatleast256bitslongforhs256signatureverification1234");
        assertThrows(IllegalStateException.class, validatorDefault::validateSecurityConfiguration);

        // Passes with strong 256-bit Base64 secret in prod
        ProductionSecurityValidator validatorStrong = new ProductionSecurityValidator(
                prodEnv, "tr8jhx41P03YyswbG91SLKkQtfX8cdE6AhNxNRs5ku8=");
        assertDoesNotThrow(validatorStrong::validateSecurityConfiguration);
    }
}
