package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.security.JwtTokenService;
import com.certgen.v2.testutil.TestJwtTokenFactory;
import com.certgen.v2.service.AuthService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
@DisplayName("Phase 1 Security: JWT Authentication & RBAC Verification")
public class JwtRbacSecurityIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("Should enforce authentication: reject unauthenticated access with 401")
    void testUnauthenticatedAccessRejected() throws Exception {
        mockMvc.perform(get("/api/v1/admin/settings"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/superadmin/metrics"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Should enforce RBAC: ISSUER cannot access ORG_ADMIN endpoint")
    void testIssuerCannotAccessOrgAdminEndpoint() throws Exception {
        UUID orgId = createTestOrganization("Security Org", "sec-org-" + UUID.randomUUID());
        UUID issuerId = UUID.randomUUID();
        String issuerEmail = "issuer-" + UUID.randomUUID() + "@example.com";

        adminJdbcTemplate.update(
                "INSERT INTO users (id, organization_id, email, password_hash, role, status) VALUES (?, ?, ?, ?, 'ISSUER', 'ACTIVE')",
                issuerId, orgId, issuerEmail, passwordEncoder.encode("Secret123")
        );

        String issuerToken = jwtTokenService.generateTenantToken(issuerId, orgId, issuerEmail, "ISSUER");

        // ISSUER accessing ISSUER endpoint -> 200 OK
        mockMvc.perform(get("/api/v1/issuer/tasks")
                        .header("Authorization", "Bearer " + issuerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCESS"));

        // ISSUER accessing ORG_ADMIN endpoint -> 403 Forbidden
        mockMvc.perform(get("/api/v1/admin/settings")
                        .header("Authorization", "Bearer " + issuerToken))
                .andExpect(status().isForbidden());

        // ISSUER accessing SUPER_ADMIN endpoint -> 403 Forbidden
        mockMvc.perform(get("/api/superadmin/metrics")
                        .header("Authorization", "Bearer " + issuerToken))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Should enforce RBAC: ORG_ADMIN has access to org settings and issuer tasks")
    void testOrgAdminAccess() throws Exception {
        UUID orgId = createTestOrganization("Admin Org", "adm-org-" + UUID.randomUUID());
        UUID adminId = UUID.randomUUID();
        String adminEmail = "admin-" + UUID.randomUUID() + "@example.com";

        adminJdbcTemplate.update(
                "INSERT INTO users (id, organization_id, email, password_hash, role, status) VALUES (?, ?, ?, ?, 'ORG_ADMIN', 'ACTIVE')",
                adminId, orgId, adminEmail, passwordEncoder.encode("Secret123")
        );

        String adminToken = jwtTokenService.generateTenantToken(adminId, orgId, adminEmail, "ORG_ADMIN");

        // ORG_ADMIN accessing admin settings -> 200 OK
        mockMvc.perform(get("/api/v1/admin/settings")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roleRequired").value("ORG_ADMIN"));

        // ORG_ADMIN accessing issuer tasks -> 200 OK
        mockMvc.perform(get("/api/v1/issuer/tasks")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());

        // ORG_ADMIN cannot access super admin platform endpoint -> 403 Forbidden
        mockMvc.perform(get("/api/superadmin/metrics")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Should enforce RBAC: SUPER_ADMIN has access to platform endpoints")
    void testSuperAdminAccess() throws Exception {
        UUID platformAdminId = UUID.randomUUID();
        String superEmail = "super-" + UUID.randomUUID() + "@certgen.com";

        adminJdbcTemplate.update(
                "INSERT INTO platform_admins (id, email, password_hash, is_active) VALUES (?, ?, ?, true)",
                platformAdminId, superEmail, passwordEncoder.encode("SuperSecret123")
        );

        String superToken = TestJwtTokenFactory.createSuperAdminToken(platformAdminId, superEmail);

        mockMvc.perform(get("/api/superadmin/metrics")
                        .header("Authorization", "Bearer " + superToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.scope").value("PLATFORM_GLOBAL"))
                .andExpect(jsonPath("$.isSuperAdminContext").value(true));
    }

    @Test
    @DisplayName("Should register organization and issue JWT through public auth endpoint")
    void testPublicRegistrationAndLoginFlow() throws Exception {
        String slug = "flow-org-" + System.currentTimeMillis();
        String regJson = String.format(
                "{\"orgName\":\"Flow Org\",\"slug\":\"%s\",\"adminEmail\":\"flow@example.com\",\"password\":\"Pass123!\"}",
                slug
        );

        mockMvc.perform(post("/api/v1/auth/register-org")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(regJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isString())
                .andExpect(jsonPath("$.role").value("ORG_ADMIN"));

        // Login with newly created user
        String loginJson = "{\"email\":\"flow@example.com\",\"password\":\"Pass123!\"}";
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(loginJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").isString())
                .andExpect(jsonPath("$.role").value("ORG_ADMIN"));
    }
}

