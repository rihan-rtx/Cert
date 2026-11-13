package com.certgen.v2.controller;

import com.certgen.v2.dto.*;
import com.certgen.v2.security.TenantContextHolder;
import com.certgen.v2.service.TemplateService;
import com.certgen.v2.service.pdf.PdfRenderEngineService;
import com.certgen.v2.service.pdf.PdfSanitizerService;
import com.certgen.v2.service.pdf.SanitizedAssetResult;
import com.certgen.v2.service.storage.StorageService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping
public class TemplateController {

    private static final Logger log = LoggerFactory.getLogger(TemplateController.class);

    private final TemplateService templateService;
    private final PdfSanitizerService sanitizerService;
    private final PdfRenderEngineService renderEngineService;
    private final StorageService storageService;

    public TemplateController(
            TemplateService templateService,
            PdfSanitizerService sanitizerService,
            PdfRenderEngineService renderEngineService,
            StorageService storageService) {
        this.templateService = templateService;
        this.sanitizerService = sanitizerService;
        this.renderEngineService = renderEngineService;
        this.storageService = storageService;
    }

    @GetMapping("/api/templates")
    public ResponseEntity<List<TemplateResponseDto>> listTemplates(
            @RequestParam(name = "includeArchived", defaultValue = "false") boolean includeArchived) {
        UUID tenantId = getAuthenticatedTenantId();
        return ResponseEntity.ok(templateService.listTemplates(tenantId, includeArchived));
    }

    @PostMapping("/api/templates")
    public ResponseEntity<TemplateResponseDto> createTemplate(@Valid @RequestBody CreateTemplateRequest request) {
        UUID tenantId = getAuthenticatedTenantId();
        TemplateResponseDto response = templateService.createTemplate(tenantId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/api/templates/{id}")
    public ResponseEntity<TemplateResponseDto> getTemplate(@PathVariable("id") UUID templateId) {
        UUID tenantId = getAuthenticatedTenantId();
        return ResponseEntity.ok(templateService.getTemplate(tenantId, templateId));
    }

    @DeleteMapping("/api/templates/{id}")
    public ResponseEntity<Void> archiveTemplate(@PathVariable("id") UUID templateId) {
        UUID tenantId = getAuthenticatedTenantId();
        templateService.archiveTemplate(tenantId, templateId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/templates/{id}/versions")
    public ResponseEntity<TemplateVersionResponseDto> createTemplateVersion(
            @PathVariable("id") UUID templateId,
            @Valid @RequestBody CreateTemplateVersionRequest request) {
        UUID tenantId = getAuthenticatedTenantId();
        TemplateVersionResponseDto response = templateService.createTemplateVersion(tenantId, templateId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/api/templates/{id}/versions")
    public ResponseEntity<List<TemplateVersionResponseDto>> listTemplateVersions(@PathVariable("id") UUID templateId) {
        UUID tenantId = getAuthenticatedTenantId();
        return ResponseEntity.ok(templateService.listTemplateVersions(tenantId, templateId));
    }

    @GetMapping("/api/templates/{id}/versions/{versionNumber}")
    public ResponseEntity<TemplateVersionResponseDto> getTemplateVersion(
            @PathVariable("id") UUID templateId,
            @PathVariable("versionNumber") int versionNumber) {
        UUID tenantId = getAuthenticatedTenantId();
        return ResponseEntity.ok(templateService.getTemplateVersion(tenantId, templateId, versionNumber));
    }

    @PostMapping(value = "/api/templates/upload-asset", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<TemplateAssetUploadResponse> uploadAsset(@RequestParam("file") MultipartFile file) throws IOException {
        if (file.isEmpty()) {
            throw new IllegalArgumentException("Upload file is empty");
        }

        byte[] fileBytes = file.getBytes();
        SanitizedAssetResult result = sanitizerService.validateAndSanitize(fileBytes, file.getOriginalFilename());

        String fileUrl = storageService.storeTemplateAsset(
                file.getOriginalFilename(),
                result.sanitizedBytes(),
                result.mediaType()
        );

        TemplateAssetUploadResponse response = new TemplateAssetUploadResponse(
                fileUrl,
                result.fileType(),
                result.mediaType(),
                result.widthPt(),
                result.heightPt(),
                result.rotation(),
                result.orientation(),
                result.fileSizeBytes()
        );

        return ResponseEntity.ok(response);
    }

    @PostMapping(value = "/api/templates/preview", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> previewTemplate(@RequestBody TemplatePreviewRequest request) throws Exception {
        UUID tenantId = getAuthenticatedTenantId();

        byte[] bgBytes;
        String bgType;
        LayoutDefinitionDto layout;

        if (request.getTemplateVersionId() != null) {
            TemplateVersionResponseDto version = templateService.getTemplateVersionById(tenantId, request.getTemplateVersionId());
            bgBytes = storageService.loadAsset(version.backgroundFileUrl());
            bgType = version.backgroundType();
            layout = version.layout();
        } else {
            if (request.getBackgroundFileUrl() == null || request.getBackgroundFileUrl().isBlank()) {
                throw new IllegalArgumentException("Background file URL is required for preview");
            }
            bgBytes = storageService.loadAsset(request.getBackgroundFileUrl());
            bgType = request.getBackgroundType() != null ? request.getBackgroundType() : "PDF";
            layout = request.getLayout();
        }

        Map<String, String> data = request.getSampleData();
        if (data == null) {
            data = new HashMap<>();
        }
        if (!data.containsKey("recipient_name")) data.put("recipient_name", "Jane Doe");
        if (!data.containsKey("course_name")) data.put("course_name", "Professional Certificate Program");
        if (!data.containsKey("certificate_id")) data.put("certificate_id", "CERT-PREVIEW-001");
        if (!data.containsKey("issue_date")) data.put("issue_date", "2026-11-13");
        if (!data.containsKey("verification_url")) data.put("verification_url", "https://certgen.io/verify?certId=CERT-PREVIEW-001");

        byte[] renderedPdf = renderEngineService.renderCertificate(bgBytes, bgType, layout, data);

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"preview.pdf\"")
                .contentType(MediaType.APPLICATION_PDF)
                .body(renderedPdf);
    }

    @GetMapping("/uploads/templates/{filename}")
    public ResponseEntity<byte[]> serveTemplateAsset(@PathVariable("filename") String filename) throws IOException {
        byte[] assetBytes = storageService.loadAsset("/uploads/templates/" + filename);
        MediaType mediaType = MediaType.APPLICATION_OCTET_STREAM;
        if (filename.endsWith(".pdf")) {
            mediaType = MediaType.APPLICATION_PDF;
        } else if (filename.endsWith(".png")) {
            mediaType = MediaType.IMAGE_PNG;
        } else if (filename.endsWith(".jpg") || filename.endsWith(".jpeg")) {
            mediaType = MediaType.IMAGE_JPEG;
        }

        return ResponseEntity.ok()
                .contentType(mediaType)
                .body(assetBytes);
    }

    private UUID getAuthenticatedTenantId() {
        UUID tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null) {
            throw new IllegalStateException("No active tenant context found for authenticated user.");
        }
        return tenantId;
    }
}

