package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.dto.CreatePaymentOrderRequest;
import com.certgen.v2.dto.CreateTemplateRequest;
import com.certgen.v2.dto.LayoutDefinitionDto;
import com.certgen.v2.dto.SingleCertificateIssueRequest;
import com.certgen.v2.security.JwtTokenService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
@DisplayName("Milestone 6.5: Organization Lifecycle Enforcement (Suspended & Archived) Tests")
public class OrganizationLifecycleIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    @Qualifier("superAdminJdbcTemplate")
    private JdbcTemplate superAdminJdbcTemplate;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private ObjectMapper objectMapper;

    private UUID createOrgWithStatus(String name, String slug, String status) {
        UUID orgId = UUID.randomUUID();
        superAdminJdbcTemplate.update("""
            INSERT INTO organizations (id, name, slug, status, settings_json)
            VALUES (?, ?, ?, ?, '{}'::jsonb)
            """, orgId, name, slug, status);
        return orgId;
    }

    private String createOrgAdminToken(UUID orgId, String email) {
        UUID userId = UUID.randomUUID();
        superAdminJdbcTemplate.update("""
            INSERT INTO users (id, organization_id, email, password_hash, role, status)
            VALUES (?, ?, ?, 'hash', 'ORG_ADMIN', 'ACTIVE')
            """, userId, orgId, email);
        return jwtTokenService.generateTenantToken(userId, orgId, email, "ORG_ADMIN");
    }

    @Test
    @DisplayName("Suspended Organization: Core tenant operations rejected with HTTP 403 Forbidden")
    void testSuspendedOrganizationRestrictedAcrossOperations() throws Exception {
        UUID orgId = createOrgWithStatus("Suspended Corp", "suspended-" + UUID.randomUUID().toString().substring(0, 8), "SUSPENDED");
        String token = createOrgAdminToken(orgId, "admin@suspended.org");

        // 1. Template Creation rejected with HTTP 403
        CreateTemplateRequest templateReq = new CreateTemplateRequest();
        templateReq.setName("Restricted Template");
        templateReq.setBackgroundFileUrl("https://storage.certgen.com/templates/bg.pdf");
        LayoutDefinitionDto layout = new LayoutDefinitionDto(842, 595, "LANDSCAPE", List.of());
        templateReq.setLayout(layout);

        mockMvc.perform(post("/api/templates")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(templateReq)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Organization Suspended"));

        // 2. Certificate Issuance rejected with HTTP 403
        SingleCertificateIssueRequest issueReq = new SingleCertificateIssueRequest();
        issueReq.setRecipientName("Alice Suspended");
        issueReq.setRecipientEmail("alice@test.com");
        issueReq.setCourseName("Security Ops");
        issueReq.setTemplateVersionId(UUID.randomUUID());

        mockMvc.perform(post("/api/certificates/issue")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(issueReq)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Organization Suspended"));

        // 3. Payment Order Creation rejected with HTTP 403
        CreatePaymentOrderRequest paymentReq = new CreatePaymentOrderRequest(UUID.randomUUID());

        mockMvc.perform(post("/api/wallets/orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(paymentReq)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Organization Suspended"));
    }

    @Test
    @DisplayName("Archived Organization: Operations permanently disabled with HTTP 410 Gone")
    void testArchivedOrganizationPermanentlyDisabled() throws Exception {
        UUID orgId = createOrgWithStatus("Archived Corp", "archived-" + UUID.randomUUID().toString().substring(0, 8), "ARCHIVED");
        String token = createOrgAdminToken(orgId, "admin@archived.org");

        // 1. Template Creation rejected with HTTP 410 Gone
        CreateTemplateRequest templateReq = new CreateTemplateRequest();
        templateReq.setName("Archived Template");
        templateReq.setBackgroundFileUrl("https://storage.certgen.com/templates/bg.pdf");
        LayoutDefinitionDto layout = new LayoutDefinitionDto(842, 595, "LANDSCAPE", List.of());
        templateReq.setLayout(layout);

        mockMvc.perform(post("/api/templates")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(templateReq)))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.error").value("Organization Archived"));

        // 2. Certificate Issuance rejected with HTTP 410 Gone
        SingleCertificateIssueRequest issueReq = new SingleCertificateIssueRequest();
        issueReq.setRecipientName("Bob Archived");
        issueReq.setRecipientEmail("bob@test.com");
        issueReq.setCourseName("Retired Course");
        issueReq.setTemplateVersionId(UUID.randomUUID());

        mockMvc.perform(post("/api/certificates/issue")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(issueReq)))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.error").value("Organization Archived"));

        // 3. Payment Order Creation rejected with HTTP 410 Gone
        CreatePaymentOrderRequest paymentReq = new CreatePaymentOrderRequest(UUID.randomUUID());

        mockMvc.perform(post("/api/wallets/orders")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(paymentReq)))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.error").value("Organization Archived"));
    }
}
