package com.certgen.v2.service.pdf;

import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;

import java.awt.geom.AffineTransform;
import java.awt.geom.Point2D;
import java.io.IOException;

/**
 * Deterministic Transformation Pipeline for mapping Fabric.js normalized percentage coordinates
 * (0.0 ... 1.0) to PDF point coordinates (72 DPI) across MediaBox, CropBox origins and page rotations.
 * Adheres strictly to Section 5.2 of V2_UPDATE_PLAN.md.
 */
public class CoordinateTransformationService {

    public record TextPosition(
            float baselineX,
            float baselineY,
            float textWidthPt,
            float textHeightPt,
            int rotation
    ) {}

    /**
     * Calculates the target affine transformation according to Section 5.2.
     */
    public static AffineTransform calculateTransform(PDPage page, float xPct, float yPct, float elementWidthPt, float elementHeightPt) {
        Point2D.Float point = calculateTargetPoint(page, xPct, yPct, elementWidthPt, elementHeightPt);
        return AffineTransform.getTranslateInstance(point.x, point.y);
    }

    /**
     * Calculates the lower-left target coordinate (targetX, targetY) for bounding boxes (images, QR codes, rectangles).
     */
    public static Point2D.Float calculateTargetPoint(PDPage page, float xPct, float yPct, float elementWidthPt, float elementHeightPt) {
        PDRectangle cropBox = page.getCropBox() != null ? page.getCropBox() : page.getMediaBox();
        int rotation = page.getRotation();
        rotation = ((rotation % 360) + 360) % 360;

        float xMin = cropBox.getLowerLeftX();
        float yMin = cropBox.getLowerLeftY();
        float width = cropBox.getWidth();
        float height = cropBox.getHeight();

        float targetX;
        float targetY;

        float xPt = (xPct <= 1.0f && xPct >= 0.0f) ? (xPct * width) : xPct;
        float yPt = (yPct <= 1.0f && yPct >= 0.0f) ? (height - (yPct * height) - elementHeightPt) : yPct;

        switch (rotation) {
            case 90:
                // Visually: width is height, height is width
                targetX = xMin + ((yPct <= 1.0f && yPct >= 0.0f) ? (yPct * height) : yPt);
                targetY = yMin + ((xPct <= 1.0f && xPct >= 0.0f) ? (xPct * width) : xPt);
                break;
            case 180:
                targetX = xMin + width - ((xPct <= 1.0f && xPct >= 0.0f) ? (xPct * width) : xPt) - elementWidthPt;
                targetY = yMin + ((yPct <= 1.0f && yPct >= 0.0f) ? (yPct * height) : yPt);
                break;
            case 270:
                targetX = xMin + width - ((yPct <= 1.0f && yPct >= 0.0f) ? (yPct * height) : yPt) - elementHeightPt;
                targetY = yMin + height - ((xPct <= 1.0f && xPct >= 0.0f) ? (xPct * width) : xPt) - elementWidthPt;
                break;
            case 0:
            default:
                targetX = xMin + xPt;
                targetY = yMin + yPt;
                break;
        }

        return new Point2D.Float(targetX, targetY);
    }

    /**
     * Calculates the exact text baseline coordinates, handling font metrics, ascender baseline alignment,
     * and horizontal text alignment (LEFT, CENTER, RIGHT).
     */
    public static TextPosition calculateTextPosition(
            PDPage page,
            float xPct,
            float yPct,
            float elementWidthPt,
            float elementHeightPt,
            PDFont font,
            float fontSize,
            String text,
            String alignment
    ) throws IOException {
        PDRectangle cropBox = page.getCropBox() != null ? page.getCropBox() : page.getMediaBox();
        int rotation = page.getRotation();
        rotation = ((rotation % 360) + 360) % 360;

        float stringWidth = (font.getStringWidth(text != null ? text : "") / 1000.0f) * fontSize;
        float ascentPt = getFontAscent(font, fontSize);

        // Alignment offset within the element bounding box
        float alignOffset = 0.0f;
        if ("CENTER".equalsIgnoreCase(alignment)) {
            alignOffset = Math.max(0, (elementWidthPt - stringWidth) / 2.0f);
        } else if ("RIGHT".equalsIgnoreCase(alignment)) {
            alignOffset = Math.max(0, elementWidthPt - stringWidth);
        }

        Point2D.Float origin = calculateTargetPoint(page, xPct, yPct, elementWidthPt, elementHeightPt);

        float baselineX;
        float baselineY;

        switch (rotation) {
            case 90:
                baselineX = origin.x;
                baselineY = origin.y + alignOffset;
                break;
            case 180:
                baselineX = origin.x + (elementWidthPt - stringWidth - alignOffset);
                baselineY = origin.y;
                break;
            case 270:
                baselineX = origin.x;
                baselineY = origin.y + (elementHeightPt - alignOffset);
                break;
            case 0:
            default:
                if (xPct > 1.0f || yPct > 1.0f) {
                    // Absolute point positioning from legacy templates (e.g. Jav(a)lution)
                    if ("CENTER".equalsIgnoreCase(alignment)) {
                        baselineX = origin.x - (stringWidth / 2.0f);
                    } else if ("RIGHT".equalsIgnoreCase(alignment)) {
                        baselineX = origin.x - stringWidth;
                    } else {
                        baselineX = origin.x;
                    }
                    baselineY = origin.y;
                } else {
                    baselineX = origin.x + alignOffset;
                    // In PDF space, lower-left origin is (origin.x, origin.y).
                    // The top of the bounding box is (origin.y + elementHeightPt).
                    // The text baseline sits at (top - ascentPt).
                    baselineY = origin.y + elementHeightPt - ascentPt;
                }
                break;
        }

        return new TextPosition(baselineX, baselineY, stringWidth, fontSize, rotation);
    }

    private static float getFontAscent(PDFont font, float fontSize) {
        PDFontDescriptor descriptor = font.getFontDescriptor();
        if (descriptor != null) {
            float capHeight = descriptor.getCapHeight();
            if (capHeight > 0) {
                return (capHeight / 1000.0f) * fontSize;
            }
            float ascent = descriptor.getAscent();
            if (ascent > 0) {
                return (ascent / 1000.0f) * fontSize;
            }
        }
        // Fallback for standard Type 1 fonts where descriptor may be null
        return 0.72f * fontSize;
    }
}

