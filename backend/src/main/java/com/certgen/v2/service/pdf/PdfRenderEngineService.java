package com.certgen.v2.service.pdf;

import com.certgen.v2.dto.LayoutDefinitionDto;
import com.certgen.v2.dto.LayoutElementDto;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

@Service
public class PdfRenderEngineService {

    private static final Logger log = LoggerFactory.getLogger(PdfRenderEngineService.class);

    /**
     * Renders a certificate PDF by overlaying dynamic placeholders onto a vector PDF or image template.
     * Pure vector backgrounds are preserved without rasterization.
     */
    public byte[] renderCertificate(
            byte[] templateBytes,
            String backgroundType,
            LayoutDefinitionDto layout,
            Map<String, String> dynamicData
    ) throws Exception {
        if (templateBytes == null || templateBytes.length == 0) {
            throw new IllegalArgumentException("Template bytes cannot be empty.");
        }
        if (layout == null) {
            throw new IllegalArgumentException("Layout definition cannot be null.");
        }

        PDDocument document;
        PDPage targetPage;
        boolean isNewDocument = false;

        if ("PDF".equalsIgnoreCase(backgroundType)) {
            // Load vector PDF template directly - preserving vector quality
            document = Loader.loadPDF(templateBytes);
            if (document.getNumberOfPages() < 1) {
                document.close();
                throw new IllegalArgumentException("PDF template has no pages.");
            }
            targetPage = document.getPage(0);
        } else {
            // Image background (PNG, JPG)
            isNewDocument = true;
            document = new PDDocument();
            float pageWidth = layout.getCanvasWidth() > 0 ? layout.getCanvasWidth() : 842.0f; // A4 landscape default
            float pageHeight = layout.getCanvasHeight() > 0 ? layout.getCanvasHeight() : 595.0f;
            targetPage = new PDPage(new PDRectangle(pageWidth, pageHeight));
            document.addPage(targetPage);

            // Draw image background
            try {
                String bgName = (templateBytes.length > 2 && templateBytes[0] == (byte) 0xFF && templateBytes[1] == (byte) 0xD8)
                        ? "template-bg.jpg"
                        : "template-bg.png";
                PDImageXObject bgImage = PDImageXObject.createFromByteArray(document, templateBytes, bgName);
                try (PDPageContentStream bgStream = new PDPageContentStream(document, targetPage)) {
                    bgStream.drawImage(bgImage, 0, 0, pageWidth, pageHeight);
                }
            } catch (Exception e) {
                log.warn("Could not draw image background: {}", e.getMessage());
            }
        }

        try {
            PDRectangle cropBox = targetPage.getCropBox() != null ? targetPage.getCropBox() : targetPage.getMediaBox();
            float pageW = cropBox.getWidth();
            float pageH = cropBox.getHeight();

            // Append dynamic elements directly over the page content stream
            try (PDPageContentStream contentStream = new PDPageContentStream(
                    document,
                    targetPage,
                    PDPageContentStream.AppendMode.APPEND,
                    true,
                    true
            )) {
                if (layout.getElements() != null) {
                    for (LayoutElementDto element : layout.getElements()) {
                        renderElement(document, contentStream, targetPage, element, dynamicData, pageW, pageH);
                    }
                }
            }

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            document.save(baos);
            return baos.toByteArray();
        } finally {
            document.close();
        }
    }

    private void renderElement(
            PDDocument document,
            PDPageContentStream contentStream,
            PDPage page,
            LayoutElementDto element,
            Map<String, String> data,
            float pageW,
            float pageH
    ) throws Exception {
        String type = element.getType() != null ? element.getType().toLowerCase() : "text";

        // Calculate element width and height in points
        float elemWidthPt = element.getWidth() <= 1.0f ? element.getWidth() * pageW : element.getWidth();
        float elemHeightPt = element.getHeight() <= 1.0f ? element.getHeight() * pageH : element.getHeight();

        if (elemWidthPt <= 0) elemWidthPt = 200.0f;
        if (elemHeightPt <= 0) elemHeightPt = element.getFontSize() * 1.5f;

        switch (type) {
            case "qr_code":
            case "qrcode":
                renderQrCode(document, contentStream, page, element, data, elemWidthPt, elemHeightPt);
                break;
            case "image":
                renderImageElement(document, contentStream, page, element, data, elemWidthPt, elemHeightPt);
                break;
            case "text":
            default:
                renderTextElement(contentStream, page, element, data, elemWidthPt, elemHeightPt);
                break;
        }
    }

    private void renderTextElement(
            PDPageContentStream contentStream,
            PDPage page,
            LayoutElementDto element,
            Map<String, String> data,
            float elemWidthPt,
            float elemHeightPt
    ) throws IOException {
        String rawText = resolveValue(element, data);
        if (rawText == null || rawText.isEmpty()) {
            return;
        }

        PDFont font = selectFont(element.getFontFamily(), element.getFontStyle());
        float fontSize = element.getFontSize() > 0 ? element.getFontSize() : 18.0f;
        Color color = parseColor(element);

        float x = element.getX();
        float y = element.getY();
        String alignment = element.getAlignment();

        if (x == 0.0f && y == 0.0f) {
            alignment = "CENTER";
            x = 421.0f;
            String key = element.getKey() != null ? element.getKey().toLowerCase() : "";
            switch (key) {
                case "title":
                    y = 490.0f;
                    break;
                case "subtitle":
                    y = 430.0f;
                    break;
                case "recipient_name":
                    y = 350.0f;
                    break;
                case "course_name":
                    y = 270.0f;
                    break;
                case "issue_date":
                    y = 180.0f;
                    break;
                case "certificate_id":
                    y = 150.0f;
                    break;
                default:
                    y = 300.0f;
                    break;
            }
        }

        CoordinateTransformationService.TextPosition pos = CoordinateTransformationService.calculateTextPosition(
                page,
                x,
                y,
                elemWidthPt,
                elemHeightPt,
                font,
                fontSize,
                rawText,
                alignment
        );

        contentStream.saveGraphicsState();
        contentStream.setNonStrokingColor(color);
        contentStream.beginText();
        contentStream.setFont(font, fontSize);
        contentStream.newLineAtOffset(pos.baselineX(), pos.baselineY());
        contentStream.showText(rawText);
        contentStream.endText();
        contentStream.restoreGraphicsState();
    }

    private void renderQrCode(
            PDDocument document,
            PDPageContentStream contentStream,
            PDPage page,
            LayoutElementDto element,
            Map<String, String> data,
            float elemWidthPt,
            float elemHeightPt
    ) throws Exception {
        String qrPayload = resolveValue(element, data);
        if (qrPayload == null || qrPayload.isBlank()) {
            qrPayload = data != null ? data.getOrDefault("verification_url", data.get("certificate_id")) : null;
        }
        if (qrPayload == null || qrPayload.isBlank()) {
            qrPayload = "https://certgen.io/verify?certId=SAMPLE";
        }

        // Generate QR code bitmap via ZXing
        QRCodeWriter qrWriter = new QRCodeWriter();
        Map<EncodeHintType, Object> hints = new HashMap<>();
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.H);
        hints.put(EncodeHintType.MARGIN, 1);

        BitMatrix bitMatrix = qrWriter.encode(qrPayload, BarcodeFormat.QR_CODE, 512, 512, hints);
        BufferedImage qrImage = MatrixToImageWriter.toBufferedImage(bitMatrix);

        PDImageXObject pdQrImage = LosslessFactory.createFromImage(document, qrImage);

        // QR code is square: use minimum dimension to keep aspect ratio
        float sizePt = Math.min(elemWidthPt, elemHeightPt);

        Point2D.Float targetPoint = CoordinateTransformationService.calculateTargetPoint(
                page,
                element.getX(),
                element.getY(),
                sizePt,
                sizePt
        );

        contentStream.saveGraphicsState();
        contentStream.drawImage(pdQrImage, targetPoint.x, targetPoint.y, sizePt, sizePt);
        contentStream.restoreGraphicsState();
    }

    private void renderImageElement(
            PDDocument document,
            PDPageContentStream contentStream,
            PDPage page,
            LayoutElementDto element,
            Map<String, String> data,
            float elemWidthPt,
            float elemHeightPt
    ) throws IOException {
        String base64OrUrl = resolveValue(element, data);
        if (base64OrUrl == null || base64OrUrl.isBlank()) {
            return;
        }

        try {
            byte[] imageBytes = null;
            if (base64OrUrl.startsWith("data:image")) {
                int commaIdx = base64OrUrl.indexOf(',');
                if (commaIdx >= 0) {
                    imageBytes = java.util.Base64.getDecoder().decode(base64OrUrl.substring(commaIdx + 1));
                }
            } else if (!base64OrUrl.startsWith("http://") && !base64OrUrl.startsWith("https://")) {
                // Raw base64 string
                try {
                    imageBytes = java.util.Base64.getDecoder().decode(base64OrUrl);
                } catch (IllegalArgumentException ignored) {}
            }

            if (imageBytes != null && imageBytes.length > 0) {
                PDImageXObject pdImage = PDImageXObject.createFromByteArray(document, imageBytes, "img-" + element.getId());
                Point2D.Float targetPoint = CoordinateTransformationService.calculateTargetPoint(
                        page,
                        element.getX(),
                        element.getY(),
                        elemWidthPt,
                        elemHeightPt
                );
                contentStream.saveGraphicsState();
                contentStream.drawImage(pdImage, targetPoint.x, targetPoint.y, elemWidthPt, elemHeightPt);
                contentStream.restoreGraphicsState();
            }
        } catch (Exception e) {
            log.warn("Could not render image element {}: {}", element.getId(), e.getMessage());
        }
    }

    private String resolveValue(LayoutElementDto element, Map<String, String> data) {
        String key = element.getKey();
        if (key != null && data != null && data.containsKey(key)) {
            return data.get(key);
        }
        if (("watermark".equalsIgnoreCase(key) || "watermark".equalsIgnoreCase(element.getType())) && data != null && data.containsKey("certificate_id")) {
            return "Certificate ID: " + data.get("certificate_id");
        }
        // Support {{key}} interpolation in label or defaultValue
        String text = element.getDefaultValue() != null ? element.getDefaultValue() : element.getSampleValue();
        if (text == null && element.getLabel() != null) {
            text = element.getLabel();
        }
        if (text != null && data != null) {
            for (Map.Entry<String, String> entry : data.entrySet()) {
                text = text.replace("{{" + entry.getKey() + "}}", entry.getValue());
            }
        }
        return text;
    }

    private Color parseColor(LayoutElementDto element) {
        String hexColor = element.getColor();
        if ("watermark".equalsIgnoreCase(element.getType()) || "watermark".equalsIgnoreCase(element.getKey())) {
            if (hexColor == null || hexColor.isBlank() || "#000000".equals(hexColor)) {
                return new Color(176, 176, 176); // v1 watermark color (BaseColor(176, 176, 176))
            }
        }
        return parseColor(hexColor);
    }

    private PDFont selectFont(String fontFamily, String fontStyle) {
        String family = fontFamily != null ? fontFamily.toUpperCase() : "HELVETICA";
        String style = fontStyle != null ? fontStyle.toUpperCase() : "NORMAL";

        boolean bold = style.contains("BOLD");
        boolean italic = style.contains("ITALIC") || style.contains("OBLIQUE");

        if (family.contains("TIMES")) {
            if (bold && italic) return new PDType1Font(Standard14Fonts.FontName.TIMES_BOLD_ITALIC);
            if (bold) return new PDType1Font(Standard14Fonts.FontName.TIMES_BOLD);
            if (italic) return new PDType1Font(Standard14Fonts.FontName.TIMES_ITALIC);
            return new PDType1Font(Standard14Fonts.FontName.TIMES_ROMAN);
        } else if (family.contains("COURIER")) {
            if (bold && italic) return new PDType1Font(Standard14Fonts.FontName.COURIER_BOLD_OBLIQUE);
            if (bold) return new PDType1Font(Standard14Fonts.FontName.COURIER_BOLD);
            if (italic) return new PDType1Font(Standard14Fonts.FontName.COURIER_OBLIQUE);
            return new PDType1Font(Standard14Fonts.FontName.COURIER);
        } else {
            // HELVETICA default
            if (bold && italic) return new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD_OBLIQUE);
            if (bold) return new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            if (italic) return new PDType1Font(Standard14Fonts.FontName.HELVETICA_OBLIQUE);
            return new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        }
    }

    private Color parseColor(String hexColor) {
        if (hexColor == null || hexColor.isBlank()) {
            return Color.BLACK;
        }
        try {
            hexColor = hexColor.trim();
            if (hexColor.startsWith("#")) {
                hexColor = hexColor.substring(1);
            }
            if (hexColor.length() == 3) {
                StringBuilder sb = new StringBuilder();
                for (char c : hexColor.toCharArray()) {
                    sb.append(c).append(c);
                }
                hexColor = sb.toString();
            }
            if (hexColor.length() == 6) {
                return new Color(Integer.parseInt(hexColor, 16));
            }
        } catch (Exception e) {
            log.warn("Invalid color code: {}, defaulting to black", hexColor);
        }
        return Color.BLACK;
    }
}

