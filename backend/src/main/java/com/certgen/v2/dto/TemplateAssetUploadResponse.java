package com.certgen.v2.dto;

public record TemplateAssetUploadResponse(
        String fileUrl,
        String fileType,
        String mediaType,
        float widthPt,
        float heightPt,
        int rotation,
        String orientation,
        long fileSizeBytes
) {
}

