package com.certgen.v2.service;

import com.certgen.v2.service.email.EmailDispatchCommand;
import com.certgen.v2.service.email.EmailProvider;
import com.certgen.v2.service.email.EmailSendResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Service
public class EmailOutboxWorker {

    private static final Logger log = LoggerFactory.getLogger(EmailOutboxWorker.class);

    private final EmailOutboxService emailOutboxService;
    private final CertificateIssuanceService certificateService;
    private final EmailProvider emailProvider;
    private final JdbcTemplate superAdminJdbcTemplate;
    private final String publicVerifyBaseUrl;
    private final boolean workerEnabled;
    private final String workerId = "email-worker-" + UUID.randomUUID().toString().substring(0, 8);
    private final ExecutorService virtualThreadExecutor = Executors.newVirtualThreadPerTaskExecutor();

    public EmailOutboxWorker(
            EmailOutboxService emailOutboxService,
            CertificateIssuanceService certificateService,
            EmailProvider emailProvider,
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate superAdminJdbcTemplate,
            @Value("${app.verify.base-url:https://certgen.io/verify}") String publicVerifyBaseUrl,
            @Value("${app.email.worker.enabled:true}") boolean workerEnabled) {
        this.emailOutboxService = emailOutboxService;
        this.certificateService = certificateService;
        this.emailProvider = emailProvider;
        this.superAdminJdbcTemplate = superAdminJdbcTemplate;
        this.publicVerifyBaseUrl = publicVerifyBaseUrl.endsWith("/")
                ? publicVerifyBaseUrl.substring(0, publicVerifyBaseUrl.length() - 1)
                : publicVerifyBaseUrl;
        this.workerEnabled = workerEnabled;
    }

    public String getWorkerId() {
        return workerId;
    }

    @Scheduled(fixedDelayString = "${app.email.worker.poll-interval-ms:3000}")
    public int pollAndProcessEmails() {
        if (!workerEnabled) {
            return 0;
        }
        return processBatch(10);
    }

    public int processBatch(int limit) {
        List<UUID> claimedIds = emailOutboxService.claimPendingOutboxBatch(limit, workerId);
        if (claimedIds.isEmpty()) {
            return 0;
        }

        log.debug("Worker {} claimed {} outbox emails for delivery", workerId, claimedIds.size());
        for (UUID outboxId : claimedIds) {
            virtualThreadExecutor.submit(() -> processSingleOutboxTask(outboxId));
        }

        return claimedIds.size();
    }

    public void processSingleOutboxTask(UUID outboxId) {
        var detailsOpt = emailOutboxService.getTaskDetails(outboxId);
        if (detailsOpt.isEmpty()) {
            return;
        }

        var details = detailsOpt.get();
        long fenceToken = details.fenceToken();
        UUID orgId = details.organizationId();
        UUID certId = details.certificateId();

        try {
            // Send heartbeat prior to PDF rendering & network I/O
            emailOutboxService.renewHeartbeat(outboxId, fenceToken);

            // Fetch certificate metadata via superAdminJdbcTemplate
            String certSql = "SELECT certificate_id, recipient_name, recipient_email, course_name FROM certificates WHERE id = ?";
            List<Map<String, Object>> certRows = superAdminJdbcTemplate.queryForList(certSql, certId);
            if (certRows.isEmpty()) {
                emailOutboxService.recordFailure(outboxId, "Referenced certificate not found: " + certId, fenceToken);
                return;
            }

            Map<String, Object> certRow = certRows.get(0);
            String certCode = String.valueOf(certRow.get("certificate_id"));
            String recipientName = String.valueOf(certRow.get("recipient_name"));
            String courseName = String.valueOf(certRow.get("course_name"));
            String recipientEmail = details.recipientEmail();
            if (recipientEmail != null && (recipientEmail.endsWith(".invalid") || recipientEmail.endsWith("@unspecified.legacy.invalid"))) {
                log.info("Suppressed outbound email delivery to legacy placeholder recipient: {}", recipientEmail);
                emailOutboxService.recordPermanentSuppression(outboxId, "Permanent suppression: recipient address is an unrouteable legacy placeholder", fenceToken);
                return;
            }
            String verifyUrl = publicVerifyBaseUrl + "?certId=" + certCode;

            // Generate vector PDF on demand
            byte[] pdfBytes = null;
            try {
                pdfBytes = certificateService.renderCertificatePdf(orgId, certId);
            } catch (Exception ex) {
                log.warn("On-demand PDF render failed for cert {}: {}. Proceeding without attachment.",
                        certId, ex.getMessage());
            }

            // Build HTML email template
            String subject = "Your Certificate of Completion: " + courseName;
            String bodyHtml = buildCertificateEmailHtml(recipientName, courseName, certCode, verifyUrl);
            String attachmentName = "Certificate-" + certCode + ".pdf";

            EmailDispatchCommand command = new EmailDispatchCommand(
                    recipientEmail,
                    details.senderIdentity(),
                    subject,
                    bodyHtml,
                    pdfBytes,
                    attachmentName,
                    outboxId,
                    certId,
                    orgId
            );

            // Send via configured email provider
            EmailSendResult result = emailProvider.sendCertificateEmail(command);

            if (result.success()) {
                boolean marked = emailOutboxService.markSent(outboxId, result.providerMessageId(), fenceToken);
                if (!marked) {
                    log.warn("Worker {} completed email delivery for task {}, but fence token {} rejected",
                            workerId, outboxId, fenceToken);
                } else {
                    log.info("Email delivered for certificate {} with provider ID {}", certCode, result.providerMessageId());
                }
            } else {
                emailOutboxService.recordFailure(outboxId, result.errorMessage(), fenceToken);
            }
        } catch (Exception ex) {
            log.error("Unexpected error in worker {} processing email task {}: {}",
                    workerId, outboxId, ex.getMessage(), ex);
            emailOutboxService.recordFailure(outboxId, ex.getMessage(), fenceToken);
        }
    }

    private String buildCertificateEmailHtml(String recipientName, String courseName, String certCode, String verifyUrl) {
        return "<!DOCTYPE html>" +
                "<html><head><meta charset='UTF-8'></head>" +
                "<body style='font-family: -apple-system, BlinkMacSystemFont, Segoe UI, Roboto, Helvetica, Arial, sans-serif; background-color: #f8fafc; padding: 24px; margin: 0;'>" +
                "  <div style='max-width: 580px; margin: 0 auto; background-color: #ffffff; border: 1px solid #e2e8f0; border-radius: 12px; padding: 32px; box-shadow: 0 4px 6px -1px rgba(0,0,0,0.05);'>" +
                "    <div style='text-align: center; margin-bottom: 24px;'>" +
                "      <h1 style='color: #4f46e5; margin: 0; font-size: 24px; font-weight: 700;'>Digital Certificate Issued</h1>" +
                "    </div>" +
                "    <p style='color: #334155; font-size: 16px; line-height: 1.5;'>Dear <strong>" + escapeHtml(recipientName) + "</strong>,</p>" +
                "    <p style='color: #334155; font-size: 15px; line-height: 1.6;'>" +
                "      Congratulations on completing <strong>" + escapeHtml(courseName) + "</strong>! Your official digital credential has been generated and cryptographically registered." +
                "    </p>" +
                "    <div style='background-color: #f1f5f9; border-radius: 8px; padding: 16px; margin: 24px 0; text-align: center;'>" +
                "      <div style='font-size: 12px; color: #64748b; text-transform: uppercase; letter-spacing: 0.05em;'>Certificate Identifier</div>" +
                "      <div style='font-size: 18px; font-weight: 700; color: #0f172a; margin-top: 4px; font-family: monospace;'>" + escapeHtml(certCode) + "</div>" +
                "    </div>" +
                "    <div style='text-align: center; margin: 28px 0;'>" +
                "      <a href='" + escapeHtml(verifyUrl) + "' style='display: inline-block; background-color: #4f46e5; color: #ffffff; text-decoration: none; padding: 12px 28px; border-radius: 8px; font-weight: 600; font-size: 15px;'>Verify & Download Certificate</a>" +
                "    </div>" +
                "    <p style='color: #64748b; font-size: 13px; line-height: 1.5; border-top: 1px solid #f1f5f9; padding-top: 16px; margin-top: 24px; text-align: center;'>" +
                "      Your high-resolution vector PDF is attached to this email. You can also view and verify your credential anytime via the link above." +
                "    </p>" +
                "  </div>" +
                "</body></html>";
    }

    private String escapeHtml(String input) {
        if (input == null) return "";
        return input.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
