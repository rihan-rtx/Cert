package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.dto.OrganizationCreateRequestDto;
import com.certgen.v2.dto.OrganizationStatusUpdateRequestDto;
import com.certgen.v2.dto.OrganizationUpdateRequestDto;
import com.certgen.v2.security.JwtTokenService;
import com.certgen.v2.testutil.TestJwtTokenFactory;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
@DisplayName("Milestone 6.2: Super-Admin Organization & Platform API Integration Tests")
public class SuperAdminPlatformIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private ObjectMapper objectMapper;

    private UUID superAdminId;
    private String superAdminEmail;
    private String superAdminToken;

    @BeforeEach
    void setUpSuperAdmin() {
        superAdminId = UUID.randomUUID();
        superAdminEmail = "superadmin-" + UUID.randomUUID() + "@certgen.com";

        adminJdbcTemplate.update(
                "INSERT INTO platform_admins (id, email, password_hash, is_active) VALUES (?, ?, ?, true)",
                superAdminId, superAdminEmail, passwordEncoder.encode("PlatformPass123!")
        );

        superAdminToken = TestJwtTokenFactory.createSuperAdminToken(superAdminId, superAdminEmail);
    }

    @Test
    @DisplayName("Super-Admin: Create organization with wallet and initial admin")
    void testSuperAdminCreateOrganization() throws Exception {
        String slug = "test-corp-" + System.currentTimeMillis();
        var createReq = new OrganizationCreateRequestDto(
                "Test Corporation",
                slug,
                "admin@" + slug + ".com",
                "CorpPass123!",
                new BigDecimal("500.00"),
                Map.of("duplicate_policy", "STRICT")
        );

        String responseBody = mockMvc.perform(post("/api/superadmin/organizations")
                        .header("Authorization", "Bearer " + superAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createReq)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.name").value("Test Corporation"))
                .andExpect(jsonPath("$.slug").value(slug))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.walletBalance").value(500.00))
                .andExpect(jsonPath("$.userCount").value(1))
                .andReturn().getResponse().getContentAsString();

        JsonNode root = objectMapper.readTree(responseBody);
        UUID createdOrgId = UUID.fromString(root.get("id").asText());

        // Verify database state: organizations, wallets, users, and audit_logs
        Integer orgCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM organizations WHERE id = ?", Integer.class, createdOrgId
        );
        assertEquals(1, orgCount);

        BigDecimal balance = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?", BigDecimal.class, createdOrgId
        );
        assertEquals(0, new BigDecimal("500.00").compareTo(balance));

        Integer auditCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE organization_id = ? AND action = 'ORGANIZATION_CREATED'",
                Integer.class, createdOrgId
        );
        assertEquals(1, auditCount);

        // Verify initial prepaid credits ledger transaction recorded
        Integer txnCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM wallet_transactions WHERE organization_id = ? AND type = 'TOP_UP' AND amount = 500.00",
                Integer.class, createdOrgId
        );
        assertEquals(1, txnCount);
    }

    @Test
    @DisplayName("Super-Admin: Rejects duplicate organization slug")
    void testSuperAdminDuplicateSlugRejected() throws Exception {
        String slug = "duplicate-slug-" + System.currentTimeMillis();
        var req1 = new OrganizationCreateRequestDto("Org One", slug, "admin1@" + slug + ".com", "Pass1!", BigDecimal.ZERO, null);
        var req2 = new OrganizationCreateRequestDto("Org Two", slug, "admin2@" + slug + ".com", "Pass2!", BigDecimal.ZERO, null);

        // First creation succeeds
        mockMvc.perform(post("/api/superadmin/organizations")
                        .header("Authorization", "Bearer " + superAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req1)))
                .andExpect(status().isCreated());

        // Second creation with same slug fails with 400 Bad Request
        mockMvc.perform(post("/api/superadmin/organizations")
                        .header("Authorization", "Bearer " + superAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req2)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Organization with slug '" + slug + "' already exists"));
    }

    @Test
    @DisplayName("Super-Admin: List organizations with pagination and search filter")
    void testSuperAdminListOrganizations() throws Exception {
        String uniquePrefix = "searchable-" + System.currentTimeMillis();
        createTestOrgWithSlug("Alpha " + uniquePrefix, uniquePrefix + "-alpha");
        createTestOrgWithSlug("Beta " + uniquePrefix, uniquePrefix + "-beta");

        mockMvc.perform(get("/api/superadmin/organizations")
                        .header("Authorization", "Bearer " + superAdminToken)
                        .param("search", uniquePrefix)
                        .param("page", "0")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").value(2))
                .andExpect(jsonPath("$.items.length()").value(2));
    }

    @Test
    @DisplayName("Super-Admin: Update organization details and settings")
    void testSuperAdminUpdateOrganization() throws Exception {
        String slug = "updatable-" + System.currentTimeMillis();
        UUID orgId = createTestOrgWithSlug("Old Name", slug);

        var updateReq = new OrganizationUpdateRequestDto(
                "Brand New Name",
                Map.of("duplicate_policy", "PERMISSIVE", "custom_theme", "dark")
        );

        mockMvc.perform(put("/api/superadmin/organizations/" + orgId)
                        .header("Authorization", "Bearer " + superAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Brand New Name"))
                .andExpect(jsonPath("$.settings.duplicate_policy").value("PERMISSIVE"));

        // Verify audit log recorded
        Integer auditCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit_logs WHERE organization_id = ? AND action = 'ORGANIZATION_UPDATED'",
                Integer.class, orgId
        );
        assertEquals(1, auditCount);
    }

    @Test
    @DisplayName("Super-Admin: Update organization lifecycle status (ACTIVE -> SUSPENDED -> ARCHIVED)")
    void testSuperAdminOrganizationLifecycleStatus() throws Exception {
        String slug = "lifecycle-" + System.currentTimeMillis();
        UUID orgId = createTestOrgWithSlug("Lifecycle Org", slug);

        // 1. Suspend organization
        var suspendReq = new OrganizationStatusUpdateRequestDto("SUSPENDED", "Non-payment of platform invoice");
        mockMvc.perform(put("/api/superadmin/organizations/" + orgId + "/status")
                        .header("Authorization", "Bearer " + superAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(suspendReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUSPENDED"));

        // 2. Archive organization
        var archiveReq = new OrganizationStatusUpdateRequestDto("ARCHIVED", "Customer offboarding request");
        mockMvc.perform(put("/api/superadmin/organizations/" + orgId + "/status")
                        .header("Authorization", "Bearer " + superAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(archiveReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ARCHIVED"));

        // 3. Invalid status rejected
        var invalidReq = new OrganizationStatusUpdateRequestDto("DELETED_INVALID", "Invalid test");
        mockMvc.perform(put("/api/superadmin/organizations/" + orgId + "/status")
                        .header("Authorization", "Bearer " + superAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(invalidReq)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").isNotEmpty());
    }

    @Test
    @DisplayName("Super-Admin: List organization users")
    void testSuperAdminListOrganizationUsers() throws Exception {
        String slug = "users-org-" + System.currentTimeMillis();
        UUID orgId = createTestOrgWithSlug("Users Org", slug);

        // Create 2 users
        UUID u1 = UUID.randomUUID();
        UUID u2 = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO users (id, organization_id, email, password_hash, role, status) VALUES " +
                        "(?, ?, 'u1@test.com', 'hash', 'ORG_ADMIN', 'ACTIVE'), " +
                        "(?, ?, 'u2@test.com', 'hash', 'ISSUER', 'ACTIVE')",
                u1, orgId, u2, orgId
        );

        mockMvc.perform(get("/api/superadmin/organizations/" + orgId + "/users")
                        .header("Authorization", "Bearer " + superAdminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].email").value("u1@test.com"))
                .andExpect(jsonPath("$[1].email").value("u2@test.com"));
    }

    @Test
    @DisplayName("Platform API: Overview stats verifies INR revenue (amount_inr, not credits_awarded)")
    void testSuperAdminPlatformOverviewAndAuditLogs() throws Exception {
        UUID testOrgId = createTestOrganization("Revenue Test Org", "rev-test-" + UUID.randomUUID());
        UUID packageId = adminJdbcTemplate.queryForObject("SELECT id FROM credit_packages LIMIT 1", UUID.class);

        // Insert distinct payment orders:
        // Order 1: Captured order where credits awarded (1000) != amount in INR (499.00)
        adminJdbcTemplate.update(
                "INSERT INTO payment_orders (id, organization_id, credit_package_id, razorpay_order_id, amount_inr, credits_awarded, status) " +
                        "VALUES (?, ?, ?, ?, 499.00, 1000.00, 'SUCCESS')",
                UUID.randomUUID(), testOrgId, packageId, "order_succ_" + UUID.randomUUID()
        );

        // Order 2: Captured order where credits awarded (500) != amount in INR (299.00)
        adminJdbcTemplate.update(
                "INSERT INTO payment_orders (id, organization_id, credit_package_id, razorpay_order_id, amount_inr, credits_awarded, status) " +
                        "VALUES (?, ?, ?, ?, 299.00, 500.00, 'CAPTURED')",
                UUID.randomUUID(), testOrgId, packageId, "order_cap_" + UUID.randomUUID()
        );

        // Order 3: Failed order (should NOT be counted in revenue)
        adminJdbcTemplate.update(
                "INSERT INTO payment_orders (id, organization_id, credit_package_id, razorpay_order_id, amount_inr, credits_awarded, status) " +
                        "VALUES (?, ?, ?, ?, 1000.00, 2000.00, 'FAILED')",
                UUID.randomUUID(), testOrgId, packageId, "order_fail_" + UUID.randomUUID()
        );

        BigDecimal expectedTotalRevenueInr = adminJdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(amount_inr), 0.00) FROM payment_orders WHERE status = 'SUCCESS' OR status = 'CAPTURED'",
                BigDecimal.class
        );
        BigDecimal totalCreditsAwarded = adminJdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(credits_awarded), 0.00) FROM payment_orders WHERE status = 'SUCCESS' OR status = 'CAPTURED'",
                BigDecimal.class
        );
        assertNotNull(expectedTotalRevenueInr);
        assertNotNull(totalCreditsAwarded);
        assertNotEquals(expectedTotalRevenueInr, totalCreditsAwarded, "Credits awarded must differ from amount paid");

        mockMvc.perform(get("/api/superadmin/platform/overview")
                        .header("Authorization", "Bearer " + superAdminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalOrganizations").isNumber())
                .andExpect(jsonPath("$.activeOrganizations").isNumber())
                .andExpect(jsonPath("$.totalPlatformRevenueInr").value(expectedTotalRevenueInr.doubleValue()));

        mockMvc.perform(get("/api/superadmin/platform/audit-logs")
                        .header("Authorization", "Bearer " + superAdminToken)
                        .param("page", "0")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalItems").isNumber());
    }

    @Test
    @DisplayName("Authorization: Tenant ORG_ADMIN cannot access Super-Admin endpoints (403 Forbidden)")
    void testTenantOrgAdminForbiddenOnSuperAdminEndpoints() throws Exception {
        UUID tenantOrgId = createTestOrganization("Tenant Org", "tenant-org-" + UUID.randomUUID());
        UUID adminId = UUID.randomUUID();
        String adminEmail = "tenant-admin@" + UUID.randomUUID() + ".com";

        adminJdbcTemplate.update(
                "INSERT INTO users (id, organization_id, email, password_hash, role, status) VALUES (?, ?, ?, 'hash', 'ORG_ADMIN', 'ACTIVE')",
                adminId, tenantOrgId, adminEmail
        );

        String tenantAdminToken = jwtTokenService.generateTenantToken(adminId, tenantOrgId, adminEmail, "ORG_ADMIN");

        // Tenant admin attempting to access super-admin organization listing -> 403 Forbidden
        mockMvc.perform(get("/api/superadmin/organizations")
                        .header("Authorization", "Bearer " + tenantAdminToken))
                .andExpect(status().isForbidden());

        // Tenant admin attempting to create organization via super-admin -> 403 Forbidden
        var createReq = new OrganizationCreateRequestDto("Hack Org", "hack-slug", "hack@test.com", "P!", BigDecimal.ZERO, null);
        mockMvc.perform(post("/api/superadmin/organizations")
                        .header("Authorization", "Bearer " + tenantAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createReq)))
                .andExpect(status().isForbidden());

        // Tenant admin attempting to view platform overview -> 403 Forbidden
        mockMvc.perform(get("/api/superadmin/platform/overview")
                        .header("Authorization", "Bearer " + tenantAdminToken))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("Tenant API: Current organization profile retrieval and settings update (/api/orgs/current)")
    void testTenantCurrentOrganizationEndpoints() throws Exception {
        String slug = "my-tenant-" + System.currentTimeMillis();
        UUID tenantOrgId = createTestOrgWithSlug("My Tenant Org", slug);
        UUID adminId = UUID.randomUUID();
        String adminEmail = "admin@" + slug + ".com";

        adminJdbcTemplate.update(
                "INSERT INTO users (id, organization_id, email, password_hash, role, status) VALUES (?, ?, ?, 'hash', 'ORG_ADMIN', 'ACTIVE')",
                adminId, tenantOrgId, adminEmail
        );

        String tenantAdminToken = jwtTokenService.generateTenantToken(adminId, tenantOrgId, adminEmail, "ORG_ADMIN");

        // 1. GET /api/orgs/current -> 200 OK
        mockMvc.perform(get("/api/orgs/current")
                        .header("Authorization", "Bearer " + tenantAdminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(tenantOrgId.toString()))
                .andExpect(jsonPath("$.name").value("My Tenant Org"))
                .andExpect(jsonPath("$.slug").value(slug));

        // 2. PUT /api/orgs/current -> 200 OK (ORG_ADMIN update)
        var updateReq = new OrganizationUpdateRequestDto(
                "Renamed Tenant Org",
                Map.of("duplicate_policy", "EVENT_SCOPED", "allowed_domains", java.util.List.of("univ.edu"))
        );

        mockMvc.perform(put("/api/orgs/current")
                        .header("Authorization", "Bearer " + tenantAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Renamed Tenant Org"))
                .andExpect(jsonPath("$.settings.duplicate_policy").value("EVENT_SCOPED"));

        // 3. ISSUER attempting PUT /api/orgs/current -> 403 Forbidden
        UUID issuerId = UUID.randomUUID();
        String issuerEmail = "issuer@" + slug + ".com";
        adminJdbcTemplate.update(
                "INSERT INTO users (id, organization_id, email, password_hash, role, status) VALUES (?, ?, ?, 'hash', 'ISSUER', 'ACTIVE')",
                issuerId, tenantOrgId, issuerEmail
        );
        String issuerToken = jwtTokenService.generateTenantToken(issuerId, tenantOrgId, issuerEmail, "ISSUER");

        mockMvc.perform(put("/api/orgs/current")
                        .header("Authorization", "Bearer " + issuerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateReq)))
                .andExpect(status().isForbidden());

        // 4. ISSUER can still GET /api/orgs/current -> 200 OK
        mockMvc.perform(get("/api/orgs/current")
                        .header("Authorization", "Bearer " + issuerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Renamed Tenant Org"));
    }

    @Test
    @DisplayName("Tenant Isolation: Suspended organization cannot update settings")
    void testSuspendedOrganizationCannotUpdateSettings() throws Exception {
        String slug = "suspended-tenant-" + System.currentTimeMillis();
        UUID tenantOrgId = createTestOrgWithSlug("Suspended Org", slug);
        UUID adminId = UUID.randomUUID();
        String adminEmail = "admin@" + slug + ".com";

        adminJdbcTemplate.update(
                "INSERT INTO users (id, organization_id, email, password_hash, role, status) VALUES (?, ?, ?, 'hash', 'ORG_ADMIN', 'ACTIVE')",
                adminId, tenantOrgId, adminEmail
        );

        // Suspend the organization in database
        adminJdbcTemplate.update("UPDATE organizations SET status = 'SUSPENDED' WHERE id = ?", tenantOrgId);

        String tenantAdminToken = jwtTokenService.generateTenantToken(adminId, tenantOrgId, adminEmail, "ORG_ADMIN");

        var updateReq = new OrganizationUpdateRequestDto("New Name", Map.of());
        mockMvc.perform(put("/api/orgs/current")
                        .header("Authorization", "Bearer " + tenantAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateReq)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Cannot update settings for a suspended organization"));
    }

    @Test
    @DisplayName("Tenant Isolation: Archived organization cannot update settings")
    void testArchivedOrganizationCannotUpdateSettings() throws Exception {
        String slug = "archived-tenant-" + System.currentTimeMillis();
        UUID tenantOrgId = createTestOrgWithSlug("Archived Org", slug);
        UUID adminId = UUID.randomUUID();
        String adminEmail = "admin@" + slug + ".com";

        adminJdbcTemplate.update(
                "INSERT INTO users (id, organization_id, email, password_hash, role, status) VALUES (?, ?, ?, 'hash', 'ORG_ADMIN', 'ACTIVE')",
                adminId, tenantOrgId, adminEmail
        );

        // Archive the organization in database
        adminJdbcTemplate.update("UPDATE organizations SET status = 'ARCHIVED' WHERE id = ?", tenantOrgId);

        String tenantAdminToken = jwtTokenService.generateTenantToken(adminId, tenantOrgId, adminEmail, "ORG_ADMIN");

        var updateReq = new OrganizationUpdateRequestDto("New Name", Map.of());
        mockMvc.perform(put("/api/orgs/current")
                        .header("Authorization", "Bearer " + tenantAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateReq)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Cannot update settings for a archived organization"));
    }

    @Test
    @DisplayName("Lifecycle: Blank status change reason is rejected with 400 Bad Request")
    void testBlankStatusChangeReasonRejected() throws Exception {
        String slug = "blank-reason-" + System.currentTimeMillis();
        UUID orgId = createTestOrgWithSlug("Blank Reason Org", slug);

        // 1. Whitespace-only reason rejected
        var reqWhitespace = new OrganizationStatusUpdateRequestDto("SUSPENDED", "   ");
        mockMvc.perform(put("/api/superadmin/organizations/" + orgId + "/status")
                        .header("Authorization", "Bearer " + superAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(reqWhitespace)))
                .andExpect(status().isBadRequest());

        // 2. Empty string reason rejected
        var reqEmpty = new OrganizationStatusUpdateRequestDto("SUSPENDED", "");
        mockMvc.perform(put("/api/superadmin/organizations/" + orgId + "/status")
                        .header("Authorization", "Bearer " + superAdminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(reqEmpty)))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Security: Unauthenticated access to super-admin endpoints returns 401 Unauthorized")
    void testUnauthenticatedAccessToSuperAdminEndpointsRejected() throws Exception {
        mockMvc.perform(get("/api/superadmin/organizations"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/superadmin/platform/overview"))
                .andExpect(status().isUnauthorized());

        var createReq = new OrganizationCreateRequestDto("Anon Org", "anon-slug", "anon@test.com", "Pass1!", BigDecimal.ZERO, null);
        mockMvc.perform(post("/api/superadmin/organizations")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createReq)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Audit Log Hardening: Tenant user connection cannot UPDATE or DELETE audit_logs")
    void testAuditLogAppendOnlyEnforcedAgainstTenantUser() {
        // As tenant user (jdbcTemplate), attempting to UPDATE or DELETE audit_logs throws permission denied
        assertThrows(org.springframework.dao.DataAccessException.class, () -> {
            jdbcTemplate.update("UPDATE audit_logs SET action = 'TAMPERED'");
        });

        assertThrows(org.springframework.dao.DataAccessException.class, () -> {
            jdbcTemplate.update("DELETE FROM audit_logs");
        });
    }

    private UUID createTestOrgWithSlug(String name, String slug) {
        UUID orgId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO organizations (id, name, slug, status, settings_json) VALUES (?, ?, ?, 'ACTIVE', '{}'::jsonb)",
                orgId, name, slug
        );
        initializeWallet(orgId, new BigDecimal("100.00"), BigDecimal.ZERO);
        return orgId;
    }
}
