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
import org.springframework.web.util.HtmlUtils;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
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
        return ResponseEntity
                .ok(certificateService.listCertificates(tenantId, courseName, recipientEmail, status, page, size));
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
     * Public Verification Endpoints (v1 Backward Compatible & HTML/JSON Content
     * Negotiation)
     */
    @GetMapping("/verify")
    public ResponseEntity<?> verifyByParam(
            @RequestParam(name = "certId", required = false) String certId,
            @RequestHeader(name = HttpHeaders.ACCEPT, required = false) String acceptHeader,
            @RequestParam(name = "format", required = false) String format) {

        CertificateVerificationResponseDto dto = certificateService.verifyPublicCertificate(certId);

        boolean wantsHtml = "html".equalsIgnoreCase(format) ||
                (acceptHeader != null && acceptHeader.contains(MediaType.TEXT_HTML_VALUE)
                        && !"json".equalsIgnoreCase(format));

        if (wantsHtml) {
            String html = renderHtmlVerificationPage(dto, certId);
            return ResponseEntity.ok()
                    .contentType(MediaType.TEXT_HTML)
                    .body(html);
        }

        return ResponseEntity.ok(dto);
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

    /**
     * Public On-Demand Vector PDF Streaming (M6.3).
     * Renders in-memory via PDFBox with zero permanent disk or R2 storage.
     */
    @GetMapping(value = "/api/v1/verify/{certId}/download", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> downloadPublicCertificatePdf(@PathVariable("certId") String certId) throws Exception {
        byte[] pdfBytes = certificateService.renderPublicCertificatePdf(certId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + certId + ".pdf\"")
                .contentType(MediaType.APPLICATION_PDF)
                .body(pdfBytes);
    }

    @GetMapping(value = "/verify/download", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> downloadPublicCertificatePdfParam(
            @RequestParam("certId") String certId) throws Exception {
        return downloadPublicCertificatePdf(certId);
    }

    private String renderHtmlVerificationPage(CertificateVerificationResponseDto dto, String queryCertId) {
        String safeQueryId = queryCertId != null ? HtmlUtils.htmlEscape(queryCertId) : "";
        boolean isValid = dto != null && dto.valid();

        StringBuilder html = new StringBuilder();
        html.append(
                """
                        <!DOCTYPE html>
                        <html lang="en">
                        <head>
                            <meta charset="UTF-8">
                            <meta name="viewport" content="width=device-width, initial-scale=1.0">
                            <title>Digital Certificate Verification | CertGen</title>
                            <style>
                                :root { --primary: #4f46e5; --primary-hover: #4338ca; --bg: #0f172a; --card-bg: #1e293b; --text: #f8fafc; --muted: #94a3b8; --border: #334155; }
                                body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: var(--bg); color: var(--text); min-height: 100vh; margin: 0; padding: 24px; display: flex; flex-direction: column; align-items: center; justify-content: center; box-sizing: border-box; }
                                .container { width: 100%; max-width: 580px; }
                                .card { background: var(--card-bg); border: 1px solid var(--border); border-radius: 20px; padding: 32px; box-shadow: 0 25px 50px -12px rgba(0,0,0,0.5); }
                                .badge { display: inline-flex; align-items: center; gap: 6px; padding: 6px 14px; border-radius: 9999px; font-size: 13px; font-weight: 700; margin-bottom: 20px; }
                                .badge-success { background: rgba(16, 185, 129, 0.15); color: #34d399; border: 1px solid rgba(16, 185, 129, 0.3); }
                                .badge-danger { background: rgba(239, 68, 68, 0.15); color: #f87171; border: 1px solid rgba(239, 68, 68, 0.3); }
                                .badge-warning { background: rgba(245, 158, 11, 0.15); color: #fbbf24; border: 1px solid rgba(245, 158, 11, 0.3); }
                                h1 { font-size: 22px; font-weight: 700; margin: 0 0 8px; color: #f1f5f9; }
                                .subtitle { font-size: 13px; color: var(--muted); margin-bottom: 24px; }
                                .grid { display: grid; grid-template-columns: 140px 1fr; gap: 14px; font-size: 14px; padding: 20px 0; border-top: 1px solid var(--border); border-bottom: 1px solid var(--border); margin-bottom: 24px; }
                                .label { color: var(--muted); font-weight: 500; }
                                .value { font-weight: 600; color: #f8fafc; word-break: break-word; }
                                .btn { display: inline-flex; align-items: center; justify-content: center; gap: 8px; width: 100%; padding: 12px 20px; border-radius: 12px; font-size: 14px; font-weight: 600; text-decoration: none; transition: background-color 0.2s; box-sizing: border-box; }
                                .btn-primary { background: var(--primary); color: white; border: none; cursor: pointer; }
                                .btn-primary:hover { background: var(--primary-hover); }
                                .footer { text-align: center; margin-top: 24px; font-size: 12px; color: var(--muted); }
                            </style>
                        </head>
                        <body>
                            <div class="container">
                                <div class="card">
                        """);

        if (isValid) {
            String safeCertId = HtmlUtils.htmlEscape(dto.certificateId());
            String safeName = dto.recipientName() != null ? HtmlUtils.htmlEscape(dto.recipientName()) : "";
            String safeCourse = dto.courseName() != null ? HtmlUtils.htmlEscape(dto.courseName()) : "";
            String safeOrg = dto.organizationName() != null ? HtmlUtils.htmlEscape(dto.organizationName()) : "";
            String safeDate = dto.issueDate() != null ? HtmlUtils.htmlEscape(dto.issueDate().toString()) : "";
            String downloadUrl = "/api/v1/verify/" + URLEncoder.encode(dto.certificateId(), StandardCharsets.UTF_8)
                    + "/download";

            html.append("<div class=\"badge badge-success\">&#10003; Authentic &amp; Verified Credential</div>\n")
                    .append("<h1>Digital Certificate Verification</h1>\n")
                    .append("<div class=\"subtitle\">Cryptographically verified against the multi-tenant immutable registry.</div>\n")
                    .append("<div class=\"grid\">\n")
                    .append("    <div class=\"label\">Recipient Name:</div>\n")
                    .append("    <div class=\"value\">").append(safeName).append("</div>\n")
                    .append("    <div class=\"label\">Course / Program:</div>\n")
                    .append("    <div class=\"value\">").append(safeCourse).append("</div>\n")
                    .append("    <div class=\"label\">Issuing Org:</div>\n")
                    .append("    <div class=\"value\">").append(safeOrg).append("</div>\n")
                    .append("    <div class=\"label\">Date of Issuance:</div>\n")
                    .append("    <div class=\"value\">").append(safeDate).append("</div>\n")
                    .append("    <div class=\"label\">Certificate ID:</div>\n")
                    .append("    <div class=\"value\" style=\"font-family: monospace;\">").append(safeCertId)
                    .append("</div>\n")
                    .append("</div>\n")
                    .append("<a href=\"").append(downloadUrl)
                    .append("\" class=\"btn btn-primary\" id=\"download-btn\">&#128196; Download Vector PDF</a>\n");
        } else {
            String status = dto != null && dto.status() != null ? dto.status() : "NOT_FOUND";
            String reason = dto != null && dto.revocationReason() != null ? dto.revocationReason()
                    : "Certificate not found or invalid";
            String safeStatus = HtmlUtils.htmlEscape(status);
            String safeReason = HtmlUtils.htmlEscape(reason);

            boolean isRevoked = "REVOKED".equalsIgnoreCase(status);
            String badgeClass = isRevoked ? "badge-warning" : "badge-danger";

            html.append("""
                    <div class="badge """).append(badgeClass).append("""
                    ">&#10007; """).append(safeStatus).append("""
                    </div>
                    <h1>Verification Failed</h1>
                    <div class="subtitle">Credential status: """).append(safeReason).append("""
                    </div>
                    <div class="grid">
                        <div class="label">Queried Certificate:</div>
                        <div class="value" style="font-family: monospace;">""")
                    .append(safeQueryId.isEmpty() ? "[None Provided]" : safeQueryId).append("""
                            </div>
                            <div class="label">Status:</div>
                            <div class="value">""").append(safeStatus).append("""
                            </div>
                            <div class="label">Details:</div>
                            <div class="value">""").append(safeReason).append("""
                                                </div>
                                            </div>
                            """);
        }

        html.append("""
                        </div>
                        <div class="footer">Digital Certificate Generator v2 &bull; Verification Registry</div>
                    </div>
                </body>
                </html>
                """);

        return html.toString();
    }

    private UUID getAuthenticatedTenantId() {
        UUID tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null) {
            throw new IllegalStateException("No active tenant context found for authenticated request.");
        }
        return tenantId;
    }
}
