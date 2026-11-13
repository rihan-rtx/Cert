package com.certgen.v2.controller;

import com.certgen.v2.dto.CertificateResponseDto;
import com.certgen.v2.dto.CertificateVerificationResponseDto;
import com.certgen.v2.dto.SingleCertificateIssueRequest;
import com.certgen.v2.security.TenantContextHolder;
import com.certgen.v2.service.CertificateIssuanceService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping
public class CertificateController {

    private static final Logger log = LoggerFactory.getLogger(CertificateController.class);
    private final CertificateIssuanceService certificateService;

    public CertificateController(CertificateIssuanceService certificateService) {
        this.certificateService = certificateService;
    }

    @PostMapping("/api/certificates/issue")
    public ResponseEntity<CertificateResponseDto> issueSingleCertificate(
            @Valid @RequestBody SingleCertificateIssueRequest request) {
        UUID tenantId = getAuthenticatedTenantId();
        CertificateResponseDto response = certificateService.issueSingleCertificate(tenantId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/api/certificates")
    public ResponseEntity<List<CertificateResponseDto>> listCertificates(
            @RequestParam(name = "courseName", required = false) String courseName,
            @RequestParam(name = "recipientEmail", required = false) String recipientEmail,
            @RequestParam(name = "status", required = false) String status,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        UUID tenantId = getAuthenticatedTenantId();
        return ResponseEntity.ok(certificateService.listCertificates(tenantId, courseName, recipientEmail, status, page, size));
    }

    @GetMapping("/api/certificates/{id}")
    public ResponseEntity<CertificateResponseDto> getCertificate(@PathVariable("id") UUID id) {
        UUID tenantId = getAuthenticatedTenantId();
        return ResponseEntity.ok(certificateService.getCertificate(tenantId, id));
    }

    @GetMapping(value = "/api/certificates/{id}/download", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> downloadCertificatePdf(@PathVariable("id") UUID id) throws Exception {
        UUID tenantId = getAuthenticatedTenantId();
        CertificateResponseDto cert = certificateService.getCertificate(tenantId, id);
        byte[] pdfBytes = certificateService.renderCertificatePdf(tenantId, id);

        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + cert.certificateId() + ".pdf\"")
                .contentType(MediaType.APPLICATION_PDF)
                .body(pdfBytes);
    }

    /**
     * Public Verification Endpoints (v1 Backward Compatible)
     */
    @GetMapping("/verify")
    public ResponseEntity<CertificateVerificationResponseDto> verifyByParam(
            @RequestParam(name = "certId", required = false) String certId) {
        return ResponseEntity.ok(certificateService.verifyPublicCertificate(certId));
    }

    @GetMapping("/api/v1/verify/{certId}")
    public ResponseEntity<CertificateVerificationResponseDto> verifyByPath(
            @PathVariable("certId") String certId) {
        return ResponseEntity.ok(certificateService.verifyPublicCertificate(certId));
    }

    @GetMapping("/api/certificates/verify")
    public ResponseEntity<CertificateVerificationResponseDto> verifyCertByParam(
            @RequestParam(name = "certId", required = false) String certId) {
        return ResponseEntity.ok(certificateService.verifyPublicCertificate(certId));
    }

    private UUID getAuthenticatedTenantId() {
        UUID tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null) {
            throw new IllegalStateException("No active tenant context found for authenticated request.");
        }
        return tenantId;
    }
}

