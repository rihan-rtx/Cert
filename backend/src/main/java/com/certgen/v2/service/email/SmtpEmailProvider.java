package com.certgen.v2.service.email;

import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;

import java.util.UUID;

public class SmtpEmailProvider implements EmailProvider {

    private static final Logger log = LoggerFactory.getLogger(SmtpEmailProvider.class);

    private final JavaMailSender mailSender;

    public SmtpEmailProvider(JavaMailSender mailSender) {
        this.mailSender = mailSender;
    }

    @Override
    public EmailSendResult sendCertificateEmail(EmailDispatchCommand command) {
        try {
            MimeMessage mimeMessage = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mimeMessage, true, "UTF-8");

            helper.setFrom(command.senderIdentity());
            helper.setTo(command.recipientEmail());
            helper.setSubject(command.subject());
            helper.setText(command.bodyHtml(), true);

            if (command.pdfBytes() != null && command.pdfBytes().length > 0) {
                String filename = command.filename() != null ? command.filename() : "Certificate.pdf";
                helper.addAttachment(filename, new ByteArrayResource(command.pdfBytes()));
            }

            if (command.outboxId() != null) {
                mimeMessage.addHeader("X-CertGen-Outbox-Id", command.outboxId().toString());
            }
            if (command.certificateId() != null) {
                mimeMessage.addHeader("X-CertGen-Certificate-Id", command.certificateId().toString());
            }
            if (command.organizationId() != null) {
                mimeMessage.addHeader("X-CertGen-Org-Id", command.organizationId().toString());
            }

            mailSender.send(mimeMessage);
            String providerMessageId = "smtp-" + UUID.randomUUID();
            log.info("Sent certificate email via SMTP to {} with simulated id {}",
                    command.recipientEmail(), providerMessageId);
            return EmailSendResult.success(providerMessageId);
        } catch (Exception ex) {
            log.error("Failed to send certificate email via SMTP to {}: {}",
                    command.recipientEmail(), ex.getMessage(), ex);
            return EmailSendResult.failure(ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
        }
    }
}
