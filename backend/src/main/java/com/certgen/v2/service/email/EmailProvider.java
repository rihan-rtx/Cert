package com.certgen.v2.service.email;

public interface EmailProvider {
    EmailSendResult sendCertificateEmail(EmailDispatchCommand command);
}
