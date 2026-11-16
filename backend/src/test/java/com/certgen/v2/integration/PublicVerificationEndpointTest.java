package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.security.VerificationRateLimitFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
@DisplayName("Milestone 6.3: Public QR Verification Endpoint Tests")
public class PublicVerificationEndpointTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private VerificationRateLimitFilter rateLimitFilter;

    private UUID organizationId;
    private UUID templateVersionId;
    private final String validCertId = "CERT-VERIFY-TEST-001";
    private final String revokedCertId = "CERT-REVOKED-TEST-002";

    @BeforeEach
    void setUpTestData() {
        rateLimitFilter.reset();

        adminJdbcTemplate.update("DELETE FROM certificates WHERE certificate_id IN (?, ?)", validCertId, revokedCertId);

        organizationId = UUID.randomUUID();
        UUID templateId = UUID.randomUUID();
        templateVersionId = UUID.randomUUID();

        // Seed Organization
        adminJdbcTemplate.update(
                "INSERT INTO organizations (id, name, slug, status, created_at) " +
                        "VALUES (?, 'Acme Academy', ?, 'ACTIVE', NOW())",
                organizationId, "acme-" + organizationId.toString().substring(0, 8)
        );

        // Seed Template and Template Version
        adminJdbcTemplate.update(
                "INSERT INTO templates (id, organization_id, name, is_archived, created_at) " +
                        "VALUES (?, ?, 'Public Test Template', FALSE, NOW())",
                templateId, organizationId
        );

        String sampleLayout = "{\"elements\": [{\"key\": \"recipient_name\", \"type\": \"text\", \"x\": 0.5, \"y\": 0.5}]}";
        adminJdbcTemplate.update(
                "INSERT INTO template_versions (id, organization_id, template_id, version_number, background_file_url, background_type, page_width, page_height, orientation, layout_json, created_at) " +
                        "VALUES (?, ?, ?, 1, 'builtin://canvas/white', 'CANVAS', 842, 595, 'LANDSCAPE', ?::jsonb, NOW())",
                templateVersionId, organizationId, templateId, sampleLayout
        );

        // Seed Active Certificate
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date, status, created_at) " +
                        "VALUES (?, ?, ?, ?, 'Dr. Evelyn Reed', 'evelyn@example.com', 'Quantum Information Science', ?, 'ACTIVE', NOW())",
                UUID.randomUUID(), organizationId, templateVersionId, validCertId, LocalDate.of(2026, 6, 15)
        );

        // Seed Revoked Certificate
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date, status, revocation_reason, created_at) " +
                        "VALUES (?, ?, ?, ?, 'Marcus Vance', 'marcus@example.com', 'Bioinformatics', ?, 'REVOKED', 'Honor code violation', NOW())",
                UUID.randomUUID(), organizationId, templateVersionId, revokedCertId, LocalDate.of(2026, 4, 10)
        );
    }

    @Test
    @DisplayName("Content Negotiation: GET /verify with Accept: application/json returns valid JSON response")
    void testVerifyJsonContentNegotiation() throws Exception {
        mockMvc.perform(get("/verify")
                        .param("certId", validCertId)
                        .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.certificateId").value(validCertId))
                .andExpect(jsonPath("$.recipientName").value("Dr. Evelyn Reed"))
                .andExpect(jsonPath("$.courseName").value("Quantum Information Science"))
                .andExpect(jsonPath("$.organizationName").value("Acme Academy"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.revocationReason").doesNotExist());
    }

    @Test
    @DisplayName("Content Negotiation: GET /verify with Accept: text/html returns responsive HTML verification page")
    void testVerifyHtmlContentNegotiation() throws Exception {
        mockMvc.perform(get("/verify")
                        .param("certId", validCertId)
                        .header(HttpHeaders.ACCEPT, "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("Authentic &amp; Verified Credential")))
                .andExpect(content().string(containsString("Dr. Evelyn Reed")))
                .andExpect(content().string(containsString("Quantum Information Science")))
                .andExpect(content().string(containsString("Acme Academy")))
                .andExpect(content().string(containsString(validCertId)))
                .andExpect(content().string(containsString("/api/v1/verify/" + validCertId + "/download")));
    }

    @Test
    @DisplayName("Revoked Certificate: Returns status REVOKED and displays revocation reason in JSON and HTML")
    void testVerifyRevokedCertificate() throws Exception {
        // JSON
        mockMvc.perform(get("/verify")
                        .param("certId", revokedCertId)
                        .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.status").value("REVOKED"))
                .andExpect(jsonPath("$.revocationReason").value("Honor code violation"));

        // HTML
        mockMvc.perform(get("/verify")
                        .param("certId", revokedCertId)
                        .header(HttpHeaders.ACCEPT, MediaType.TEXT_HTML_VALUE))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("REVOKED")))
                .andExpect(content().string(containsString("Honor code violation")));
    }

    @Test
    @DisplayName("Unknown Certificate: Returns status NOT_FOUND")
    void testVerifyUnknownCertificate() throws Exception {
        mockMvc.perform(get("/verify")
                        .param("certId", "CERT-NON-EXISTENT-999")
                        .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.status").value("NOT_FOUND"));

        mockMvc.perform(get("/verify")
                        .param("certId", "CERT-NON-EXISTENT-999")
                        .header(HttpHeaders.ACCEPT, MediaType.TEXT_HTML_VALUE))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("NOT_FOUND")));
    }

    @Test
    @DisplayName("Empty Certificate ID: Returns status INVALID")
    void testVerifyEmptyCertificateId() throws Exception {
        mockMvc.perform(get("/verify")
                        .param("certId", "")
                        .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.status").value("INVALID"));
    }

    @Test
    @DisplayName("Backward-compatible Path Endpoint: GET /api/v1/verify/{certId} without authentication")
    void testVerifyByPathEndpoint() throws Exception {
        mockMvc.perform(get("/api/v1/verify/" + validCertId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.certificateId").value(validCertId));
    }

    @Test
    @DisplayName("Backward-compatible Query Endpoint: GET /api/certificates/verify?certId=...")
    void testVerifyCertByParamEndpoint() throws Exception {
        mockMvc.perform(get("/api/certificates/verify")
                        .param("certId", validCertId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.certificateId").value(validCertId));
    }
}
