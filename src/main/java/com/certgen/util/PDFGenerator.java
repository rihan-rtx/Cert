package com.certgen.util;

import com.itextpdf.text.*;
import com.itextpdf.text.pdf.PdfWriter;
import com.certgen.model.Certificate;

import java.io.ByteArrayOutputStream;
import java.text.SimpleDateFormat;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.servlet.http.HttpServletRequest;
import java.io.File;

public class PDFGenerator {

    private static final Map<String, Image> imageCache = new ConcurrentHashMap<>();

    private static Image getCachedImage(String path) throws Exception {
        if (!imageCache.containsKey(path)) {
            Image img = Image.getInstance(path);
            imageCache.put(path, img);
        }
        return Image.getInstance(imageCache.get(path));
    }

    public static byte[] generatePDF(Certificate cert, com.certgen.model.Template template, String baseUrl,
            HttpServletRequest request) {
        Document document = new Document(PageSize.A4.rotate());
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        try {
            PdfWriter writer = PdfWriter.getInstance(document, out);
            document.open();

            boolean isJavalution = template != null && template.getName() != null
                    && template.getName().toLowerCase().contains("jav(a)lution");

            if (isJavalution) {
                // STRICT JAV(A)LUTION TEMPLATE RENDERING

                // Background image (full page) - FAIL-SAFE RESOURCE STREAM LOADING
                String relativePath = template.getBackgroundImage();

                try {
                    java.io.InputStream is = request.getServletContext().getResourceAsStream(relativePath);

                    if (is == null) {
                        throw new RuntimeException("Failed to load background image from: " + relativePath);
                    }

                    Image bg = Image.getInstance(is.readAllBytes());
                    bg.scaleAbsolute(PageSize.A4.rotate().getWidth(), PageSize.A4.rotate().getHeight());
                    bg.setAbsolutePosition(0, 0);

                    com.itextpdf.text.pdf.PdfContentByte under = writer.getDirectContentUnder();
                    under.addImage(bg);
                } catch (Exception e) {
                    throw new RuntimeException("Error rendering background image: " + e.getMessage(), e);
                }

                // Fonts
                Font nameFont = FontFactory.getFont(FontFactory.TIMES_BOLDITALIC, 32, BaseColor.BLACK);
                Font watermarkFont = FontFactory.getFont(FontFactory.HELVETICA_OBLIQUE, 11,
                        new BaseColor(176, 176, 176));

                com.itextpdf.text.pdf.PdfContentByte canvas = writer.getDirectContent();

                // Participant name
                com.itextpdf.text.pdf.ColumnText.showTextAligned(
                        canvas,
                        Element.ALIGN_CENTER,
                        new Phrase(cert.getName(), nameFont),
                        420,
                        230,
                        0);

                // QR code (right side) - adjustable positioning
                try {
                    float qrX = 710; // right edge: 710+90=800, within border
                    float qrY = 200; // between paragraph and signature area
                    System.out.println("QR Position -> X: " + qrX + ", Y: " + qrY);

                    String verifyUrl = baseUrl + "/verify?certId=" + cert.getCertificateId();
                    byte[] qrBytes = QRCodeGenerator.generateTransparentQRCodeImage(verifyUrl, 90, 90);
                    Image qrCode = Image.getInstance(qrBytes);
                    qrCode.scaleAbsolute(90, 90);
                    qrCode.setAbsolutePosition(qrX, qrY);
                    document.add(qrCode);
                } catch (Exception e) {
                    System.err.println("Failed to generate Jav(a)lution QR Code: " + e.getMessage());
                }

                // Certificate ID (bottom center watermark)
                com.itextpdf.text.pdf.ColumnText.showTextAligned(
                        canvas,
                        Element.ALIGN_CENTER,
                        new Phrase("Certificate ID: " + cert.getCertificateId(), watermarkFont),
                        420,
                        30,
                        0);

            } else {
                // DEFAULT TEMPLATE RENDERING

                // Background Image
                if (template != null && template.getBackgroundImage() != null
                        && !template.getBackgroundImage().isEmpty()) {
                    try {
                        Image bg = getCachedImage(template.getBackgroundImage());
                        bg.setAbsolutePosition(0, 0);
                        bg.scaleAbsolute(PageSize.A4.rotate().getWidth(), PageSize.A4.rotate().getHeight());
                        document.add(bg);
                    } catch (Exception e) {
                        System.err.println("Background image not found: " + template.getBackgroundImage());
                    }
                }

                // Logo
                if (template != null && template.getLogoPath() != null && !template.getLogoPath().isEmpty()) {
                    try {
                        Image logo = getCachedImage(template.getLogoPath());
                        logo.setAbsolutePosition(50, PageSize.A4.rotate().getHeight() - 100);
                        logo.scaleToFit(100, 100);
                        document.add(logo);
                    } catch (Exception e) {
                        System.err.println("Logo image not found: " + template.getLogoPath());
                    }
                }

                // Font definitions
                Font titleFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 36, BaseColor.DARK_GRAY);
                Font subtitleFont = FontFactory.getFont(FontFactory.HELVETICA, 20, BaseColor.GRAY);
                Font nameFont = FontFactory.getFont(FontFactory.TIMES_BOLDITALIC, 42, BaseColor.BLACK);
                Font bodyFont = FontFactory.getFont(FontFactory.HELVETICA, 18, BaseColor.DARK_GRAY);
                Font smallFont = FontFactory.getFont(FontFactory.HELVETICA, 12, BaseColor.GRAY);

                // Title
                String titleStr = (template != null && template.getName() != null) ? template.getName()
                        : "CERTIFICATE OF COMPLETION";
                Paragraph title = new Paragraph(titleStr.toUpperCase(), titleFont);
                title.setAlignment(Element.ALIGN_CENTER);
                title.setSpacingBefore(50);
                title.setSpacingAfter(30);

                // Content Text (Subtitle)
                String contentTxt = (template != null && template.getContentText() != null) ? template.getContentText()
                        : "This is to certify that";
                Paragraph subtitle = new Paragraph(contentTxt, subtitleFont);
                subtitle.setAlignment(Element.ALIGN_CENTER);
                subtitle.setSpacingAfter(20);

                Paragraph name = new Paragraph(cert.getName().toUpperCase(), nameFont);
                name.setAlignment(Element.ALIGN_CENTER);
                name.setSpacingAfter(20);

                Paragraph body = new Paragraph(
                        "has successfully completed the course/event\n\n\"" + cert.getCourse() + "\"", bodyFont);
                body.setAlignment(Element.ALIGN_CENTER);
                body.setSpacingAfter(50);

                SimpleDateFormat sdf = new SimpleDateFormat("MMM dd, yyyy");
                String dateFormatted = sdf.format(cert.getDate());

                Paragraph datePar = new Paragraph("Issued on: " + dateFormatted, smallFont);
                datePar.setAlignment(Element.ALIGN_CENTER);

                Paragraph certIdPar = new Paragraph("Certificate ID: " + cert.getCertificateId(), smallFont);
                certIdPar.setAlignment(Element.ALIGN_CENTER);
                certIdPar.setSpacingBefore(10);

                document.add(title);
                document.add(subtitle);
                document.add(name);
                document.add(body);
                document.add(datePar);
                document.add(certIdPar);

                // QR Code (Verification URL)
                try {
                    String verifyUrl = baseUrl + "/verify?certId=" + cert.getCertificateId();
                    byte[] qrBytes = QRCodeGenerator.generateQRCodeImage(verifyUrl, 100, 100);
                    Image qrCode = Image.getInstance(qrBytes);
                    // Bottom-right corner
                    qrCode.setAbsolutePosition(PageSize.A4.rotate().getWidth() - 150, 50);
                    document.add(qrCode);
                } catch (Exception e) {
                    System.err.println("Failed to generate QR Code");
                }
            }

            document.close();
        } catch (DocumentException e) {
            e.printStackTrace();
        }

        return out.toByteArray();
    }
}
