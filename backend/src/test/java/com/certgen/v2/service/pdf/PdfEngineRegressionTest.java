package com.certgen.v2.service.pdf;

import com.certgen.v2.dto.LayoutDefinitionDto;
import com.certgen.v2.dto.LayoutElementDto;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.Result;
import com.google.zxing.client.j2se.BufferedImageLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionJavaScript;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionLaunch;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class PdfEngineRegressionTest {

    private PdfSanitizerService sanitizerService;
    private PdfRenderEngineService renderEngineService;

    @BeforeEach
    void setUp() {
        sanitizerService = new PdfSanitizerService();
        renderEngineService = new PdfRenderEngineService();
    }

    @Test
    @DisplayName("Sanitization: Valid Vector PDF is accepted and metadata extracted")
    void testSanitizeValidVectorPdf() throws Exception {
        byte[] pdfBytes = createVectorPdf(842, 595, 0, 0, 0);

        SanitizedAssetResult result = sanitizerService.validateAndSanitize(pdfBytes, "certificate_template.pdf");

        assertNotNull(result);
        assertEquals("application/pdf", result.mediaType());
        assertEquals("PDF", result.fileType());
        assertEquals(1, result.pageCount());
        assertEquals(842.0f, result.widthPt());
        assertEquals(595.0f, result.heightPt());
        assertEquals(0, result.rotation());
        assertEquals("LANDSCAPE", result.orientation());
    }

    @Test
    @DisplayName("Sanitization: Valid PNG image is accepted")
    void testSanitizeValidPngImage() throws Exception {
        byte[] pngBytes = createTestImage("PNG", 800, 600);

        SanitizedAssetResult result = sanitizerService.validateAndSanitize(pngBytes, "template.png");

        assertNotNull(result);
        assertEquals("image/png", result.mediaType());
        assertEquals("PNG", result.fileType());
        assertEquals(800.0f, result.widthPt());
        assertEquals(600.0f, result.heightPt());
        assertEquals("LANDSCAPE", result.orientation());
    }

    @Test
    @DisplayName("Sanitization: File exceeding 15MB limit is strictly rejected")
    void testSanitizeOversizedFile() {
        byte[] largeBytes = new byte[16 * 1024 * 1024]; // 16 MB

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () ->
                sanitizerService.validateAndSanitize(largeBytes, "oversized.pdf"));

        assertTrue(ex.getMessage().contains("exceeds strict ceiling"));
    }

    @Test
    @DisplayName("Sanitization: Encrypted / Password-Protected PDF is rejected")
    void testSanitizeEncryptedPdf() throws Exception {
        byte[] encryptedPdfBytes = createEncryptedPdf();

        SecurityException ex = assertThrows(SecurityException.class, () ->
                sanitizerService.validateAndSanitize(encryptedPdfBytes, "encrypted.pdf"));

        assertTrue(ex.getMessage().contains("Encrypted or password-protected"));
    }

    @Test
    @DisplayName("Sanitization: Malicious PDF with OpenAction JavaScript is rejected")
    void testSanitizePdfWithJavaScriptOpenAction() throws Exception {
        byte[] maliciousBytes = createPdfWithJavaScriptAction();

        SecurityException ex = assertThrows(SecurityException.class, () ->
                sanitizerService.validateAndSanitize(maliciousBytes, "exploit.pdf"));

        assertTrue(ex.getMessage().contains("JavaScript"));
    }

    @Test
    @DisplayName("Sanitization: Malicious PDF with Launch action is rejected")
    void testSanitizePdfWithLaunchAction() throws Exception {
        byte[] maliciousBytes = createPdfWithLaunchAction();

        SecurityException ex = assertThrows(SecurityException.class, () ->
                sanitizerService.validateAndSanitize(maliciousBytes, "exploit_launch.pdf"));

        assertTrue(ex.getMessage().contains("Launch action"));
    }

    @Test
    @DisplayName("Coordinate Transformation: Strict compliance with Section 5.2 formulas across 0, 90, 180, 270 rotations")
    void testCoordinateTransformationsAllRotations() {
        PDPage page = new PDPage(new PDRectangle(0, 0, 842, 595));

        float xPct = 0.25f;
        float yPct = 0.40f;
        float elemW = 200.0f;
        float elemH = 50.0f;

        // Rotation 0
        page.setRotation(0);
        Point2D.Float pt0 = CoordinateTransformationService.calculateTargetPoint(page, xPct, yPct, elemW, elemH);
        assertEquals(0 + (0.25f * 842), pt0.x, 0.001f);
        assertEquals(0 + 595 - (0.40f * 595) - 50.0f, pt0.y, 0.001f);

        // Rotation 90
        page.setRotation(90);
        Point2D.Float pt90 = CoordinateTransformationService.calculateTargetPoint(page, xPct, yPct, elemW, elemH);
        assertEquals(0 + (0.40f * 595), pt90.x, 0.001f);
        assertEquals(0 + (0.25f * 842), pt90.y, 0.001f);

        // Rotation 180
        page.setRotation(180);
        Point2D.Float pt180 = CoordinateTransformationService.calculateTargetPoint(page, xPct, yPct, elemW, elemH);
        assertEquals(0 + 842 - (0.25f * 842) - 200.0f, pt180.x, 0.001f);
        assertEquals(0 + (0.40f * 595), pt180.y, 0.001f);

        // Rotation 270
        page.setRotation(270);
        Point2D.Float pt270 = CoordinateTransformationService.calculateTargetPoint(page, xPct, yPct, elemW, elemH);
        assertEquals(0 + 842 - (0.40f * 595) - 50.0f, pt270.x, 0.001f);
        assertEquals(0 + 595 - (0.25f * 842) - 200.0f, pt270.y, 0.001f);
    }

    @Test
    @DisplayName("Coordinate Transformation: Non-zero CropBox origin (Print Bleed) offset handling")
    void testCoordinateTransformationWithCropBoxBleed() {
        PDPage page = new PDPage(new PDRectangle(0, 0, 872, 672));
        // CropBox with (36, 36) bleed origin and 800x600 size
        page.setCropBox(new PDRectangle(36, 36, 800, 600));
        page.setRotation(0);

        Point2D.Float pt = CoordinateTransformationService.calculateTargetPoint(page, 0.1f, 0.2f, 100, 40);
        assertEquals(36 + (0.1f * 800), pt.x, 0.001f);
        assertEquals(36 + 600 - (0.2f * 600) - 40, pt.y, 0.001f);
    }

    @Test
    @DisplayName("Rendering: Vector PDF background preservation, text overlay, and decodable QR code")
    void testRenderVectorCertificateWithQrCode() throws Exception {
        byte[] vectorPdf = createVectorPdf(842, 595, 0, 0, 0);

        LayoutDefinitionDto layout = new LayoutDefinitionDto();
        layout.setCanvasWidth(842);
        layout.setCanvasHeight(595);
        layout.setOrientation("LANDSCAPE");

        List<LayoutElementDto> elements = new ArrayList<>();

        // Recipient Name text element
        LayoutElementDto nameElem = new LayoutElementDto();
        nameElem.setId("recipient_name");
        nameElem.setType("text");
        nameElem.setKey("recipient_name");
        nameElem.setX(0.2f);
        nameElem.setY(0.4f);
        nameElem.setWidth(0.6f);
        nameElem.setHeight(0.08f);
        nameElem.setFontSize(28.0f);
        nameElem.setFontFamily("HELVETICA");
        nameElem.setFontStyle("BOLD");
        nameElem.setAlignment("CENTER");
        nameElem.setColor("#1e3a8a");
        elements.add(nameElem);

        // Course Name text element
        LayoutElementDto courseElem = new LayoutElementDto();
        courseElem.setId("course_name");
        courseElem.setType("text");
        courseElem.setKey("course_name");
        courseElem.setX(0.2f);
        courseElem.setY(0.52f);
        courseElem.setWidth(0.6f);
        courseElem.setHeight(0.06f);
        courseElem.setFontSize(20.0f);
        courseElem.setFontFamily("HELVETICA");
        courseElem.setAlignment("CENTER");
        elements.add(courseElem);

        // Certificate ID text element
        LayoutElementDto idElem = new LayoutElementDto();
        idElem.setId("cert_id");
        idElem.setType("text");
        idElem.setKey("certificate_id");
        idElem.setX(0.05f);
        idElem.setY(0.90f);
        idElem.setWidth(0.4f);
        idElem.setHeight(0.04f);
        idElem.setFontSize(12.0f);
        idElem.setFontFamily("COURIER");
        elements.add(idElem);

        // QR Code element
        LayoutElementDto qrElem = new LayoutElementDto();
        qrElem.setId("qr_code");
        qrElem.setType("qr_code");
        qrElem.setKey("verification_url");
        qrElem.setX(0.85f);
        qrElem.setY(0.80f);
        qrElem.setWidth(0.10f); // 10% of width
        qrElem.setHeight(0.10f);
        elements.add(qrElem);

        layout.setElements(elements);

        Map<String, String> data = new HashMap<>();
        data.put("recipient_name", "Alexander Wright");
        data.put("course_name", "Advanced Distributed Systems");
        data.put("certificate_id", "CERT-2026-TEST-999");
        data.put("verification_url", "https://certgen.io/verify?certId=CERT-2026-TEST-999");

        // Execute rendering
        byte[] renderedPdf = renderEngineService.renderCertificate(vectorPdf, "PDF", layout, data);

        assertNotNull(renderedPdf);
        assertTrue(renderedPdf.length > vectorPdf.length, "Rendered PDF should include new appended content stream");

        // Verify PDF content: extract text using PDFTextStripper
        try (PDDocument doc = Loader.loadPDF(renderedPdf)) {
            assertEquals(1, doc.getNumberOfPages());
            PDFTextStripper stripper = new PDFTextStripper();
            String extractedText = stripper.getText(doc);

            assertTrue(extractedText.contains("Alexander Wright"), "Extracted text must contain recipient name");
            assertTrue(extractedText.contains("Advanced Distributed Systems"), "Extracted text must contain course name");
            assertTrue(extractedText.contains("CERT-2026-TEST-999"), "Extracted text must contain certificate ID");

            // Verify QR code image is present and decodable via ZXing
            PDPage page = doc.getPage(0);
            boolean qrDecoded = false;
            for (COSName name : page.getResources().getXObjectNames()) {
                if (page.getResources().isImageXObject(name)) {
                    PDImageXObject image = (PDImageXObject) page.getResources().getXObject(name);
                    BufferedImage bImg = image.getImage();
                    try {
                        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(new BufferedImageLuminanceSource(bImg)));
                        Result qrResult = new MultiFormatReader().decode(bitmap);
                        if (qrResult != null && qrResult.getText().contains("CERT-2026-TEST-999")) {
                            qrDecoded = true;
                            break;
                        }
                    } catch (Exception ignored) {}
                }
            }
            assertTrue(qrDecoded, "QR Code in PDF must be decodable and match verification URL");
        }
    }

    // Helper methods for generating test assets in-memory
    private byte[] createVectorPdf(float width, float height, float originX, float originY, int rotation) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(new PDRectangle(originX, originY, width, height));
            page.setRotation(rotation);
            doc.addPage(page);

            // Draw purely vector border and geometric ornament lines
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.setStrokingColor(Color.DARK_GRAY);
                cs.setLineWidth(4.0f);
                cs.addRect(originX + 20, originY + 20, width - 40, height - 40);
                cs.stroke();

                cs.setStrokingColor(new Color(200, 160, 50));
                cs.setLineWidth(2.0f);
                cs.moveTo(originX + 30, originY + 30);
                cs.lineTo(originX + width - 30, originY + 30);
                cs.stroke();
            }

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            doc.save(baos);
            return baos.toByteArray();
        }
    }

    private byte[] createTestImage(String format, int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);
        g.setColor(Color.BLUE);
        g.drawRect(10, 10, width - 20, height - 20);
        g.dispose();

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(image, format, baos);
        return baos.toByteArray();
    }

    private byte[] createEncryptedPdf() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            AccessPermission ap = new AccessPermission();
            StandardProtectionPolicy spp = new StandardProtectionPolicy("owner123", "user123", ap);
            spp.setEncryptionKeyLength(128);
            spp.setPermissions(ap);
            doc.protect(spp);

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            doc.save(baos);
            return baos.toByteArray();
        }
    }

    private byte[] createPdfWithJavaScriptAction() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            PDActionJavaScript jsAction = new PDActionJavaScript("app.alert('malicious exploit');");
            doc.getDocumentCatalog().setOpenAction(jsAction);

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            doc.save(baos);
            return baos.toByteArray();
        }
    }

    private byte[] createPdfWithLaunchAction() throws Exception {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            doc.addPage(page);

            PDActionLaunch launchAction = new PDActionLaunch();
            launchAction.setF("cmd.exe");

            PDAnnotationLink link = new PDAnnotationLink();
            link.setAction(launchAction);
            link.setRectangle(new PDRectangle(10, 10, 100, 50));
            page.getAnnotations().add(link);

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            doc.save(baos);
            return baos.toByteArray();
        }
    }
}
