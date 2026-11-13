package com.certgen.v2.service.pdf;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentCatalog;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.interactive.action.PDAction;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionJavaScript;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionLaunch;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.tika.Tika;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;

@Service
public class PdfSanitizerService {

    private static final Logger log = LoggerFactory.getLogger(PdfSanitizerService.class);
    public static final long MAX_FILE_SIZE_BYTES = 15L * 1024 * 1024; // 15 MB

    private final Tika tika = new Tika();

    public SanitizedAssetResult validateAndSanitize(byte[] fileBytes, String originalFilename) throws IOException {
        if (fileBytes == null || fileBytes.length == 0) {
            throw new IllegalArgumentException("Uploaded file is empty.");
        }

        if (fileBytes.length > MAX_FILE_SIZE_BYTES) {
            throw new IllegalArgumentException(String.format("File size (%d bytes) exceeds strict ceiling of %d bytes (15 MB).",
                    fileBytes.length, MAX_FILE_SIZE_BYTES));
        }

        String detectedMime = tika.detect(fileBytes, originalFilename != null ? originalFilename : "template");
        log.info("Detected MIME type: {} for file: {}", detectedMime, originalFilename);

        if ("application/pdf".equalsIgnoreCase(detectedMime)) {
            return sanitizePdf(fileBytes);
        } else if ("image/png".equalsIgnoreCase(detectedMime)) {
            return sanitizeImage(fileBytes, "PNG", detectedMime);
        } else if ("image/jpeg".equalsIgnoreCase(detectedMime) || "image/jpg".equalsIgnoreCase(detectedMime)) {
            return sanitizeImage(fileBytes, "JPG", detectedMime);
        } else {
            throw new IllegalArgumentException("Unsupported file type: " + detectedMime + ". Only PDF, PNG, and JPEG files are permitted.");
        }
    }

    private SanitizedAssetResult sanitizePdf(byte[] pdfBytes) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdfBytes)) {
            if (document.isEncrypted()) {
                throw new SecurityException("Encrypted or password-protected PDF templates are not permitted.");
            }

            int pageCount = document.getNumberOfPages();
            if (pageCount < 1) {
                throw new IllegalArgumentException("PDF contains no pages.");
            }

            PDDocumentCatalog catalog = document.getDocumentCatalog();
            inspectCatalogForSecurityThreats(catalog);

            PDPage firstPage = document.getPage(0);
            inspectPageForSecurityThreats(firstPage);

            PDRectangle cropBox = firstPage.getCropBox() != null ? firstPage.getCropBox() : firstPage.getMediaBox();
            if (cropBox == null || cropBox.getWidth() <= 0 || cropBox.getHeight() <= 0) {
                throw new IllegalArgumentException("Invalid PDF page dimensions.");
            }

            int rotation = firstPage.getRotation();
            // Normalize rotation to 0, 90, 180, 270
            rotation = ((rotation % 360) + 360) % 360;

            float rawWidth = cropBox.getWidth();
            float rawHeight = cropBox.getHeight();

            float visualWidth = (rotation == 90 || rotation == 270) ? rawHeight : rawWidth;
            float visualHeight = (rotation == 90 || rotation == 270) ? rawWidth : rawHeight;
            String orientation = visualWidth >= visualHeight ? "LANDSCAPE" : "PORTRAIT";

            return new SanitizedAssetResult(
                    "application/pdf",
                    "PDF",
                    pageCount,
                    rawWidth,
                    rawHeight,
                    rotation,
                    orientation,
                    pdfBytes.length,
                    pdfBytes
            );
        } catch (SecurityException | IllegalArgumentException e) {
            throw e;
        } catch (org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException e) {
            throw new SecurityException("Encrypted or password-protected PDF templates are not permitted: " + e.getMessage(), e);
        } catch (Exception e) {
            if (e.getCause() instanceof org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException ||
                (e.getMessage() != null && e.getMessage().toLowerCase().contains("password"))) {
                throw new SecurityException("Encrypted or password-protected PDF templates are not permitted.", e);
            }
            throw new IllegalArgumentException("Malformed or unreadable PDF document: " + e.getMessage(), e);
        }
    }

    private void inspectCatalogForSecurityThreats(PDDocumentCatalog catalog) {
        if (catalog == null) return;

        // 1. Check OpenAction
        try {
            org.apache.pdfbox.pdmodel.common.PDDestinationOrAction openAction = catalog.getOpenAction();
            if (openAction != null) {
                if (openAction instanceof PDActionJavaScript || openAction instanceof PDActionLaunch) {
                    throw new SecurityException("PDF contains active execution OpenAction (" + openAction.getClass().getSimpleName() + ").");
                }
                if (openAction instanceof PDAction action) {
                    COSDictionary actionDict = action.getCOSObject();
                    checkDangerousCosDictionary(actionDict, "OpenAction");
                } else if (openAction.getCOSObject() instanceof COSDictionary cosDict) {
                    checkDangerousCosDictionary(cosDict, "OpenAction");
                }
            }
        } catch (IOException e) {
            log.warn("Could not inspect OpenAction: {}", e.getMessage());
        }

        // 2. Check Names dictionary for JavaScript or EmbeddedFiles
        if (catalog.getNames() != null) {
            if (catalog.getNames().getJavaScript() != null) {
                throw new SecurityException("PDF contains embedded JavaScript name tree.");
            }
            if (catalog.getNames().getEmbeddedFiles() != null) {
                throw new SecurityException("PDF contains embedded files / attachments.");
            }
        }

        // 3. Check Catalog dictionary directly
        COSDictionary catalogDict = catalog.getCOSObject();
        if (catalogDict.containsKey(COSName.getPDFName("JavaScript")) ||
                catalogDict.containsKey(COSName.getPDFName("JS")) ||
                catalogDict.containsKey(COSName.getPDFName("EmbeddedFiles"))) {
            throw new SecurityException("PDF Catalog dictionary contains active scripting or embedded files.");
        }
    }

    private void inspectPageForSecurityThreats(PDPage page) {
        if (page == null) return;

        try {
            List<PDAnnotation> annotations = page.getAnnotations();
            if (annotations != null) {
                for (PDAnnotation annotation : annotations) {
                    COSDictionary annotDict = annotation.getCOSObject();
                    if (annotDict != null) {
                        checkDangerousCosDictionary(annotDict, "Annotation");
                        COSBase actionBase = annotDict.getDictionaryObject(COSName.A);
                        if (actionBase instanceof COSDictionary actionDict) {
                            checkDangerousCosDictionary(actionDict, "Annotation Action");
                        }
                    }
                }
            }
        } catch (IOException e) {
            log.warn("Could not inspect page annotations: {}", e.getMessage());
        }

        COSDictionary pageDict = page.getCOSObject();
        checkDangerousCosDictionary(pageDict, "Page");
    }

    private void checkDangerousCosDictionary(COSDictionary dict, String location) {
        if (dict == null) return;

        COSName sName = dict.getCOSName(COSName.S);
        if (dict.containsKey(COSName.getPDFName("Launch")) ||
                (sName != null && "Launch".equalsIgnoreCase(sName.getName()))) {
            throw new SecurityException("PDF " + location + " contains Launch action.");
        }
        if (dict.containsKey(COSName.getPDFName("JS")) || dict.containsKey(COSName.getPDFName("JavaScript")) ||
                (sName != null && "JavaScript".equalsIgnoreCase(sName.getName()))) {
            throw new SecurityException("PDF " + location + " contains JavaScript action.");
        }
        if (dict.containsKey(COSName.getPDFName("SubmitForm")) || dict.containsKey(COSName.getPDFName("ImportData")) ||
                (sName != null && "ImportData".equalsIgnoreCase(sName.getName()))) {
            throw new SecurityException("PDF " + location + " contains form transmission action.");
        }
    }

    private SanitizedAssetResult sanitizeImage(byte[] imageBytes, String fileType, String mediaType) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(imageBytes));
        if (image == null) {
            throw new IllegalArgumentException("Malformed or unreadable image file.");
        }

        int widthPx = image.getWidth();
        int heightPx = image.getHeight();

        if (widthPx <= 0 || heightPx <= 0) {
            throw new IllegalArgumentException("Invalid image dimensions.");
        }

        // Standard PDF resolution is 72 DPI. If raster image is 300 DPI, we preserve aspect ratio.
        // For default canvas points, we map standard A4 proportions or preserve point size.
        float widthPt = widthPx;
        float heightPt = heightPx;
        String orientation = widthPt >= heightPt ? "LANDSCAPE" : "PORTRAIT";

        return new SanitizedAssetResult(
                mediaType,
                fileType,
                1,
                widthPt,
                heightPt,
                0,
                orientation,
                imageBytes.length,
                imageBytes
        );
    }
}
