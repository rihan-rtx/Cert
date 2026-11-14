package com.certgen.v2.service.email;

import java.util.UUID;

public record EmailDispatchCommand(
        String recipientEmail,
        String senderIdentity,
        String subject,
        String bodyHtml,
        byte[] pdfBytes,
        String filename,
        UUID outboxId,
        UUID certificateId,
        UUID organizationId
) {
    public EmailDispatchCommand(
            String recipientEmail,
            String senderIdentity,
            String subject,
            String bodyHtml,
            byte[] pdfBytes,
            String filename
    ) {
        this(recipientEmail, senderIdentity, subject, bodyHtml, pdfBytes, filename, null, null, null);
    }
}
