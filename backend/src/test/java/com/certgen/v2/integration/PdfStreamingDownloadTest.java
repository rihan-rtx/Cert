package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.security.VerificationRateLimitFilter;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
@DisplayName("Milestone 6.3: Public On-Demand PDF Streaming Tests")
public class PdfStreamingDownloadTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private VerificationRateLimitFilter rateLimitFilter;

    private UUID organizationId;
    private UUID templateVersionId;
    private final String certId = "CERT-STREAM-TEST-888";

    @BeforeEach
    void setUpTestData() {
        rateLimitFilter.reset();

        adminJdbcTemplate.update("DELETE FROM certificates WHERE certificate_id = ?", certId);

        organizationId = UUID.randomUUID();
        UUID templateId = UUID.randomUUID();
        templateVersionId = UUID.randomUUID();

        // Seed Organization
        adminJdbcTemplate.update(
                "INSERT INTO organizations (id, name, slug, status, created_at) " +
                        "VALUES (?, 'Starlight University', ?, 'ACTIVE', NOW())",
                organizationId, "starlight-" + organizationId.toString().substring(0, 8)
        );

        // Seed Template and Template Version
        adminJdbcTemplate.update(
                "INSERT INTO templates (id, organization_id, name, is_archived, created_at) " +
                        "VALUES (?, ?, 'Streaming Test Template', FALSE, NOW())",
                templateId, organizationId
        );

        String sampleLayout = """
            {
                "canvasWidth": 842,
                "canvasHeight": 595,
                "elements": [
                    { "key": "recipient_name", "type": "text", "x": 0.5, "y": 0.4, "fontSize": 32, "fontFamily": "TIMES", "fontStyle": "BOLD_ITALIC" },
                    { "key": "course_name", "type": "text", "x": 0.5, "y": 0.5, "fontSize": 20, "fontFamily": "HELVETICA" },
                    { "key": "qr_code", "type": "qr_code", "x": 0.8, "y": 0.8, "width": 80, "height": 80 }
                ]
            }
            """;

        adminJdbcTemplate.update(
                "INSERT INTO template_versions (id, organization_id, template_id, version_number, background_file_url, background_type, page_width, page_height, orientation, layout_json, created_at) " +
                        "VALUES (?, ?, ?, 1, 'builtin://canvas/white', 'CANVAS', 842, 595, 'LANDSCAPE', ?::jsonb, NOW())",
                templateVersionId, organizationId, templateId, sampleLayout
        );

        // Seed Certificate
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date, status, created_at) " +
                        "VALUES (?, ?, ?, ?, 'Seraphina Albright', 'seraphina@example.com', 'Astrophysics & Cosmology', ?, 'ACTIVE', NOW())",
                UUID.randomUUID(), organizationId, templateVersionId, certId, LocalDate.of(2026, 9, 20)
        );
    }

    @Test
    @DisplayName("Public Download: GET /api/v1/verify/{certId}/download streams vector PDF without authentication")
    void testPublicDownloadPdfPath() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/verify/" + certId + "/download"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + certId + ".pdf\""))
                .andReturn();

        byte[] pdfBytes = result.getResponse().getContentAsByteArray();
        assertNotNull(pdfBytes);
        assertTrue(pdfBytes.length > 500, "Generated PDF must contain valid binary data");

        // Verify PDF Header and Content via PDFBox
        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            assertEquals(1, doc.getNumberOfPages());
            PDFTextStripper stripper = new PDFTextStripper();
            String text = stripper.getText(doc);
            assertTrue(text.contains("Seraphina Albright"), "Rendered PDF must contain recipient name");
            assertTrue(text.contains("Astrophysics & Cosmology"), "Rendered PDF must contain course name");
        }
    }

    @Test
    @DisplayName("Public Download: GET /verify/download?certId=... alias streams vector PDF")
    void testPublicDownloadPdfParamAlias() throws Exception {
        MvcResult result = mockMvc.perform(get("/verify/download").param("certId", certId))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PDF_VALUE))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + certId + ".pdf\""))
                .andReturn();

        byte[] pdfBytes = result.getResponse().getContentAsByteArray();
        assertNotNull(pdfBytes);
        assertTrue(pdfBytes.length > 500);
    }

    @Test
    @DisplayName("Public Download: Unknown certificate ID returns HTTP 404 NOT FOUND")
    void testPublicDownloadUnknownCertificate() throws Exception {
        mockMvc.perform(get("/api/v1/verify/CERT-DOES-NOT-EXIST-404/download"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("Certificate not found: CERT-DOES-NOT-EXIST-404"));
    }

    @Test
    @DisplayName("Zero Storage Invariant: Streaming PDF generation must NOT persist PDF files to disk")
    void testZeroPermanentDiskStorage() throws Exception {
        Path uploadDir = Paths.get("./uploads");
        long initialPdfCount = countPdfs(uploadDir);

        // Perform public download
        mockMvc.perform(get("/api/v1/verify/" + certId + "/download"))
                .andExpect(status().isOk());

        long finalPdfCount = countPdfs(uploadDir);
        assertEquals(initialPdfCount, finalPdfCount, "Public on-demand PDF streaming must never save PDF files to disk");
    }

    private long countPdfs(Path dir) {
        if (!Files.exists(dir)) return 0;
        try (Stream<Path> stream = Files.walk(dir)) {
            return stream.filter(p -> p.toString().endsWith(".pdf")).count();
        } catch (Exception e) {
            return 0;
        }
    }
}
