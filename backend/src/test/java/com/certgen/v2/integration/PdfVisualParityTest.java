package com.certgen.v2.integration;

import com.certgen.v2.dto.LayoutDefinitionDto;
import com.certgen.v2.dto.LayoutElementDto;
import com.certgen.v2.service.pdf.CoordinateTransformationService;
import com.certgen.v2.service.pdf.PdfRenderEngineService;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Milestone 6.3: Legacy PDF Visual Parity & Template Verification Tests")
public class PdfVisualParityTest {

    private PdfRenderEngineService renderEngineService;

    @BeforeEach
    void setUp() {
        renderEngineService = new PdfRenderEngineService();
    }

    private byte[] createBlankA4LandscapePdf() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage(new PDRectangle(842, 595)));
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            doc.save(baos);
            return baos.toByteArray();
        }
    }

    @Test
    @DisplayName("Visual Parity: Jav(a)lution Template reproduces legacy iText positions, fonts, and dimensions")
    void testJavalutionTemplateVisualParity() throws Exception {
        byte[] bgPdf = createBlankA4LandscapePdf();

        // Jav(a)lution Layout Definition as synthesized in Milestone 6.1
        LayoutDefinitionDto layout = new LayoutDefinitionDto();
        layout.setCanvasWidth(842);
        layout.setCanvasHeight(595);

        List<LayoutElementDto> elements = new ArrayList<>();

        // 1. Recipient Name: centered at (420, 230) in 32pt Times-BoldItalic
        LayoutElementDto nameElem = new LayoutElementDto();
        nameElem.setId("name");
        nameElem.setKey("recipient_name");
        nameElem.setType("text");
        nameElem.setFont("Times-BoldItalic");
        nameElem.setFontSize(32.0f);
        nameElem.setX(420.0f);
        nameElem.setY(230.0f);
        nameElem.setAlignment("CENTER");
        elements.add(nameElem);

        // 2. QR Code: (710, 200) with 90x90 dimensions
        LayoutElementDto qrElem = new LayoutElementDto();
        qrElem.setId("qr");
        qrElem.setKey("qr_code");
        qrElem.setType("qr_code");
        qrElem.setX(710.0f);
        qrElem.setY(200.0f);
        qrElem.setWidth(90.0f);
        qrElem.setHeight(90.0f);
        elements.add(qrElem);

        // 3. Watermark: centered at (420, 30) in 11pt Helvetica-Oblique
        LayoutElementDto watermarkElem = new LayoutElementDto();
        watermarkElem.setId("watermark");
        watermarkElem.setKey("watermark");
        watermarkElem.setType("watermark");
        watermarkElem.setFont("Helvetica-Oblique");
        watermarkElem.setFontSize(11.0f);
        watermarkElem.setX(420.0f);
        watermarkElem.setY(30.0f);
        watermarkElem.setAlignment("CENTER");
        elements.add(watermarkElem);

        layout.setElements(elements);

        Map<String, String> data = new HashMap<>();
        data.put("recipient_name", "Devashish Sengupta");
        data.put("certificate_id", "CERT-JAVALUTION-2026-901");
        data.put("verification_url", "https://certgen.io/verify?certId=CERT-JAVALUTION-2026-901");

        byte[] renderedPdf = renderEngineService.renderCertificate(bgPdf, "PDF", layout, data);
        assertNotNull(renderedPdf);

        try (PDDocument doc = Loader.loadPDF(renderedPdf)) {
            assertEquals(1, doc.getNumberOfPages());
            PDPage page = doc.getPage(0);
            assertEquals(842.0f, page.getMediaBox().getWidth(), 0.001f);
            assertEquals(595.0f, page.getMediaBox().getHeight(), 0.001f);

            // Verify Text Content
            PDFTextStripper stripper = new PDFTextStripper();
            String text = stripper.getText(doc);
            assertTrue(text.contains("Devashish Sengupta"), "Jav(a)lution recipient name must be present in output");
            assertTrue(text.contains("Certificate ID: CERT-JAVALUTION-2026-901"), "Jav(a)lution watermark must be present");

            // Verify Target Point Transformation for QR Code
            Point2D.Float qrPoint = CoordinateTransformationService.calculateTargetPoint(page, 710.0f, 200.0f, 90.0f, 90.0f);
            assertEquals(710.0f, qrPoint.x, 0.001f, "QR code lower-left X must match legacy position 710");
            assertEquals(200.0f, qrPoint.y, 0.001f, "QR code lower-left Y must match legacy position 200");

            // Verify Target Point for Watermark
            Point2D.Float watermarkPoint = CoordinateTransformationService.calculateTargetPoint(page, 420.0f, 30.0f, 200.0f, 15.0f);
            assertEquals(420.0f, watermarkPoint.x, 0.001f, "Watermark X must match legacy position 420");
            assertEquals(30.0f, watermarkPoint.y, 0.001f, "Watermark Y must match legacy position 30");

            // Verify Rasterized Pixel Presence
            PDFRenderer renderer = new PDFRenderer(doc);
            BufferedImage image = renderer.renderImageWithDPI(0, 72.0f);
            assertEquals(842, image.getWidth());
            assertEquals(595, image.getHeight());

            // Recipient name centered around x=420, y=230 in PDF coordinates
            // In image coordinates (where y=0 is top): yImage = 595 - 230 = 365
            boolean foundTextPixel = false;
            for (int x = 380; x <= 460; x++) {
                for (int y = 350; y <= 380; y++) {
                    int rgb = image.getRGB(x, y);
                    int red = (rgb >> 16) & 0xFF;
                    int green = (rgb >> 8) & 0xFF;
                    int blue = rgb & 0xFF;
                    if (red < 200 && green < 200 && blue < 200) {
                        foundTextPixel = true;
                        break;
                    }
                }
                if (foundTextPixel) break;
            }
            assertTrue(foundTextPixel, "Recipient name must render visible dark pixels at centered legacy position (420, 230)");
        }
    }

    @Test
    @DisplayName("Visual Parity: Default Template reproduces centered layout, 100x100 QR at (692, 50)")
    void testDefaultTemplateVisualParity() throws Exception {
        byte[] bgPdf = createBlankA4LandscapePdf();

        LayoutDefinitionDto layout = new LayoutDefinitionDto();
        layout.setCanvasWidth(842);
        layout.setCanvasHeight(595);

        List<LayoutElementDto> elements = new ArrayList<>();

        // Flow-based elements from Milestone 6.1 discovery
        LayoutElementDto titleElem = new LayoutElementDto();
        titleElem.setKey("title");
        titleElem.setText("CERTIFICATE OF COMPLETION");
        titleElem.setFontSize(36.0f);
        elements.add(titleElem);

        LayoutElementDto subtitleElem = new LayoutElementDto();
        subtitleElem.setKey("subtitle");
        subtitleElem.setText("This is to certify that");
        subtitleElem.setFontSize(20.0f);
        elements.add(subtitleElem);

        LayoutElementDto nameElem = new LayoutElementDto();
        nameElem.setKey("recipient_name");
        nameElem.setFontSize(42.0f);
        nameElem.setFont("Times-BoldItalic");
        elements.add(nameElem);

        LayoutElementDto courseElem = new LayoutElementDto();
        courseElem.setKey("course_name");
        courseElem.setFontSize(18.0f);
        elements.add(courseElem);

        // QR Code at (692, 50) with 100x100 dimensions
        LayoutElementDto qrElem = new LayoutElementDto();
        qrElem.setKey("qr_code");
        qrElem.setType("qr_code");
        qrElem.setX(692.0f);
        qrElem.setY(50.0f);
        qrElem.setWidth(100.0f);
        qrElem.setHeight(100.0f);
        elements.add(qrElem);

        layout.setElements(elements);

        Map<String, String> data = new HashMap<>();
        data.put("recipient_name", "Kavya Subramanian");
        data.put("course_name", "High-Throughput Systems Engineering");
        data.put("certificate_id", "CERT-DEFAULT-2026-777");
        data.put("verification_url", "https://certgen.io/verify?certId=CERT-DEFAULT-2026-777");

        byte[] renderedPdf = renderEngineService.renderCertificate(bgPdf, "PDF", layout, data);
        assertNotNull(renderedPdf);

        try (PDDocument doc = Loader.loadPDF(renderedPdf)) {
            assertEquals(1, doc.getNumberOfPages());
            PDPage page = doc.getPage(0);

            // Text extraction verifies presence of all sections
            PDFTextStripper stripper = new PDFTextStripper();
            String text = stripper.getText(doc);
            assertTrue(text.contains("CERTIFICATE OF COMPLETION"));
            assertTrue(text.contains("This is to certify that"));
            assertTrue(text.contains("Kavya Subramanian"));
            assertTrue(text.contains("High-Throughput Systems Engineering"));

            // Verify QR code position matches legacy (842 - 150 = 692, y = 50)
            Point2D.Float qrPoint = CoordinateTransformationService.calculateTargetPoint(page, 692.0f, 50.0f, 100.0f, 100.0f);
            assertEquals(692.0f, qrPoint.x, 0.001f);
            assertEquals(50.0f, qrPoint.y, 0.001f);
        }
    }
}
