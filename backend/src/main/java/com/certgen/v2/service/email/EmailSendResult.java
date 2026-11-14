package com.certgen.v2.service.email;

public record EmailSendResult(
        boolean success,
        String providerMessageId,
        String errorMessage
) {
    public static EmailSendResult success(String providerMessageId) {
        return new EmailSendResult(true, providerMessageId, null);
    }

    public static EmailSendResult failure(String errorMessage) {
        return new EmailSendResult(false, null, errorMessage);
    }
}
