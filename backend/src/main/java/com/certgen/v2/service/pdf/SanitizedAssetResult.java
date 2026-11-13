package com.certgen.v2.service.pdf;

public record SanitizedAssetResult(
        String mediaType,      // "application/pdf", "image/png", "image/jpeg"
        String fileType,       // "PDF", "PNG", "JPG"
        int pageCount,         // 1 for images, >= 1 for PDF
        float widthPt,         // points (72 DPI)
        float heightPt,        // points (72 DPI)
        int rotation,          // 0, 90, 180, 270
        String orientation,    // "LANDSCAPE" or "PORTRAIT"
        long fileSizeBytes,
        byte[] sanitizedBytes
) {
}

