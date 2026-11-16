package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.security.VerificationRateLimitFilter;
import com.certgen.v2.service.CertificateIssuanceService;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.Result;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.awt.image.BufferedImage;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
@DisplayName("Milestone 6.3: QR-Code Extraction, Decoding & End-to-End Verification Tests")
public class QrCodeDecodingTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CertificateIssuanceService certificateService;

    @Autowired
    private VerificationRateLimitFilter rateLimitFilter;

    private UUID organizationId;
    private UUID javalutionVersionId;
    private UUID defaultVersionId;

    private final String javalutionCertId = "CERT-QR-DEC-JAVALUTION-101";
    private final String defaultCertId = "CERT-QR-DEC-DEFAULT-102";

    @BeforeEach
    void setUpTestData() {
        rateLimitFilter.reset();

        adminJdbcTemplate.update("DELETE FROM certificates WHERE certificate_id IN (?, ?)", javalutionCertId, defaultCertId);

        organizationId = UUID.randomUUID();

        // 1. Seed Organization
        adminJdbcTemplate.update(
                "INSERT INTO organizations (id, name, slug, status, created_at) " +
                        "VALUES (?, 'Apex Institute', ?, 'ACTIVE', NOW())",
                organizationId, "apex-" + organizationId.toString().substring(0, 8)
        );

        // 2. Seed Jav(a)lution Template
        UUID javalutionTemplateId = UUID.randomUUID();
        javalutionVersionId = UUID.randomUUID();

        String javalutionLayout = """
            {
                "title": "Jav(a)lution Certificate",
                "type": "JAVALUTION",
                "canvasWidth": 842,
                "canvasHeight": 595,
                "elements": [
                    { "key": "recipient_name", "type": "text", "font": "Times-BoldItalic", "fontSize": 32, "x": 420, "y": 230, "alignment": "CENTER" },
                    { "key": "qr_code", "type": "qr_code", "x": 710, "y": 200, "width": 90, "height": 90 },
                    { "key": "watermark", "type": "watermark", "font": "Helvetica-Oblique", "fontSize": 11, "x": 420, "y": 30, "alignment": "CENTER" }
                ]
            }
            """;

        adminJdbcTemplate.update(
                "INSERT INTO templates (id, organization_id, name, is_archived, created_at) VALUES (?, ?, 'Jav(a)lution Event', FALSE, NOW())",
                javalutionTemplateId, organizationId
        );
        adminJdbcTemplate.update(
                "INSERT INTO template_versions (id, organization_id, template_id, version_number, background_file_url, background_type, page_width, page_height, orientation, layout_json, created_at) " +
                        "VALUES (?, ?, ?, 1, 'builtin://canvas/white', 'CANVAS', 842, 595, 'LANDSCAPE', ?::jsonb, NOW())",
                javalutionVersionId, organizationId, javalutionTemplateId, javalutionLayout
        );

        // 3. Seed Default Template
        UUID defaultTemplateId = UUID.randomUUID();
        defaultVersionId = UUID.randomUUID();

        String defaultLayout = """
            {
                "title": "DEFAULT TEMPLATE",
                "type": "DEFAULT_TEMPLATE",
                "canvasWidth": 842,
                "canvasHeight": 595,
                "elements": [
                    { "key": "title", "text": "CERTIFICATE OF COMPLETION", "fontSize": 36 },
                    { "key": "subtitle", "text": "This is to certify that", "fontSize": 20 },
                    { "key": "recipient_name", "type": "text", "fontSize": 42, "font": "Times-BoldItalic" },
                    { "key": "course_name", "type": "text", "fontSize": 18 },
                    { "key": "qr_code", "type": "qr_code", "x": 692, "y": 50, "width": 100, "height": 100 }
                ]
            }
            """;

        adminJdbcTemplate.update(
                "INSERT INTO templates (id, organization_id, name, is_archived, created_at) VALUES (?, ?, 'Default Template', FALSE, NOW())",
                defaultTemplateId, organizationId
        );
        adminJdbcTemplate.update(
                "INSERT INTO template_versions (id, organization_id, template_id, version_number, background_file_url, background_type, page_width, page_height, orientation, layout_json, created_at) " +
                        "VALUES (?, ?, ?, 1, 'builtin://canvas/white', 'CANVAS', 842, 595, 'LANDSCAPE', ?::jsonb, NOW())",
                defaultVersionId, organizationId, defaultTemplateId, defaultLayout
        );

        // 4. Seed Certificates
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date, status, created_at) " +
                        "VALUES (?, ?, ?, ?, 'Ananya Sharma', 'ananya@apex.edu', 'Cloud Native Architecture', ?, 'ACTIVE', NOW())",
                UUID.randomUUID(), organizationId, javalutionVersionId, javalutionCertId, LocalDate.of(2026, 10, 1)
        );

        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date, status, created_at) " +
                        "VALUES (?, ?, ?, ?, 'Vikramaditya Rao', 'vikram@apex.edu', 'Enterprise Blockchain Systems', ?, 'ACTIVE', NOW())",
                UUID.randomUUID(), organizationId, defaultVersionId, defaultCertId, LocalDate.of(2026, 10, 5)
        );
    }

    @Test
    @DisplayName("QR Code Decoding: Jav(a)lution QR code extracted via ZXing, decodes to /verify URL, and successfully verifies")
    void testJavalutionQrCodeExtractionAndVerification() throws Exception {
        byte[] pdfBytes = certificateService.renderPublicCertificatePdf(javalutionCertId);
        assertNotNull(pdfBytes);

        String decodedPayload = null;

        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            assertEquals(1, doc.getNumberOfPages());
            PDPage page = doc.getPage(0);

            // Extract image objects from PDF page
            for (COSName name : page.getResources().getXObjectNames()) {
                if (page.getResources().isImageXObject(name)) {
                    PDImageXObject imgObj = (PDImageXObject) page.getResources().getXObject(name);
                    BufferedImage bImg = imgObj.getImage();

                    try {
                        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(bImg)));
                        Result qrResult = new MultiFormatReader().decode(bitmap);
                        if (qrResult != null && qrResult.getText().contains("certId=" + javalutionCertId)) {
                            decodedPayload = qrResult.getText();
                            break;
                        }
                    } catch (Exception ignored) {
                    }
                }
            }

            // Fallback: If not found in raw image objects, decode from rasterized page view
            if (decodedPayload == null) {
                PDFRenderer renderer = new PDFRenderer(doc);
                BufferedImage pageImage = renderer.renderImageWithDPI(0, 150.0f);
                BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(pageImage)));
                Result qrResult = new MultiFormatReader().decode(bitmap);
                if (qrResult != null) {
                    decodedPayload = qrResult.getText();
                }
            }
        }

        assertNotNull(decodedPayload, "QR Code must be present and decodable via ZXing");
        assertTrue(decodedPayload.contains("/verify?certId=" + javalutionCertId),
                "Decoded QR payload [" + decodedPayload + "] must match historical verification URL format");

        // Follow the decoded URL: execute public verification endpoint
        mockMvc.perform(get("/verify")
                        .param("certId", javalutionCertId)
                        .header("Accept", MediaType.APPLICATION_JSON_VALUE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.certificateId").value(javalutionCertId))
                .andExpect(jsonPath("$.recipientName").value("Ananya Sharma"));
    }

    @Test
    @DisplayName("QR Code Decoding: Default Template QR code extracted via ZXing, decodes to /verify URL, and verifies")
    void testDefaultTemplateQrCodeExtractionAndVerification() throws Exception {
        byte[] pdfBytes = certificateService.renderPublicCertificatePdf(defaultCertId);
        assertNotNull(pdfBytes);

        String decodedPayload = null;

        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            assertEquals(1, doc.getNumberOfPages());
            PDPage page = doc.getPage(0);

            for (COSName name : page.getResources().getXObjectNames()) {
                if (page.getResources().isImageXObject(name)) {
                    PDImageXObject imgObj = (PDImageXObject) page.getResources().getXObject(name);
                    BufferedImage bImg = imgObj.getImage();

                    try {
                        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(bImg)));
                        Result qrResult = new MultiFormatReader().decode(bitmap);
                        if (qrResult != null && qrResult.getText().contains("certId=" + defaultCertId)) {
                            decodedPayload = qrResult.getText();
                            break;
                        }
                    } catch (Exception ignored) {
                    }
                }
            }

            if (decodedPayload == null) {
                PDFRenderer renderer = new PDFRenderer(doc);
                BufferedImage pageImage = renderer.renderImageWithDPI(0, 150.0f);
                BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(pageImage)));
                Result qrResult = new MultiFormatReader().decode(bitmap);
                if (qrResult != null) {
                    decodedPayload = qrResult.getText();
                }
            }
        }

        assertNotNull(decodedPayload, "Default Template QR Code must be decodable via ZXing");
        assertTrue(decodedPayload.contains("/verify?certId=" + defaultCertId),
                "Decoded QR payload must contain certId=" + defaultCertId);

        // Verify that the decoded URL resolves
        mockMvc.perform(get("/verify")
                        .param("certId", defaultCertId)
                        .header("Accept", MediaType.APPLICATION_JSON_VALUE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.certificateId").value(defaultCertId))
                .andExpect(jsonPath("$.recipientName").value("Vikramaditya Rao"));
    }
}
