package com.certgen.v2.service.email;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.mail.javamail.MimeMessageHelper;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.EmailContent;
import software.amazon.awssdk.services.sesv2.model.RawMessage;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;
import software.amazon.awssdk.services.sesv2.model.SendEmailResponse;

import java.io.ByteArrayOutputStream;
import java.util.Properties;

public class AwsSesEmailProvider implements EmailProvider {

    private static final Logger log = LoggerFactory.getLogger(AwsSesEmailProvider.class);

    private final SesV2Client sesV2Client;

    public AwsSesEmailProvider(SesV2Client sesV2Client) {
        this.sesV2Client = sesV2Client;
    }

    @Override
    public EmailSendResult sendCertificateEmail(EmailDispatchCommand command) {
        try {
            Session session = Session.getDefaultInstance(new Properties());
            MimeMessage mimeMessage = new MimeMessage(session);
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

            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            mimeMessage.writeTo(outputStream);

            SendEmailRequest request = SendEmailRequest.builder()
                    .content(EmailContent.builder()
                            .raw(RawMessage.builder()
                                    .data(SdkBytes.fromByteArray(outputStream.toByteArray()))
                                    .build())
                            .build())
                    .build();

            SendEmailResponse response = sesV2Client.sendEmail(request);
            log.info("Sent certificate email via Amazon SES v2 to {} with messageId {}",
                    command.recipientEmail(), response.messageId());
            return EmailSendResult.success(response.messageId());
        } catch (Exception ex) {
            log.error("Failed to send certificate email via Amazon SES v2 to {}: {}",
                    command.recipientEmail(), ex.getMessage(), ex);
            return EmailSendResult.failure(ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
        }
    }
}
