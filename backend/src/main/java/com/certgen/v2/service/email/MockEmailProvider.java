package com.certgen.v2.service.email;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

public class MockEmailProvider implements EmailProvider {

    private static final Logger log = LoggerFactory.getLogger(MockEmailProvider.class);

    private final List<EmailDispatchCommand> sentCommands = new CopyOnWriteArrayList<>();
    private final AtomicBoolean simulateFailure = new AtomicBoolean(false);
    private String failureMessage = "Simulated provider network timeout";

    @Override
    public EmailSendResult sendCertificateEmail(EmailDispatchCommand command) {
        if (simulateFailure.get()) {
            log.warn("MockEmailProvider simulating failure for {}", command.recipientEmail());
            return EmailSendResult.failure(failureMessage);
        }

        sentCommands.add(command);
        String providerMessageId = "mock-ses-" + UUID.randomUUID();
        log.info("MockEmailProvider sent email to {} with id {}", command.recipientEmail(), providerMessageId);
        return EmailSendResult.success(providerMessageId);
    }

    public List<EmailDispatchCommand> getSentCommands() {
        return sentCommands;
    }

    public void clearSentCommands() {
        sentCommands.clear();
    }

    public void setSimulateFailure(boolean fail) {
        this.simulateFailure.set(fail);
    }

    public void setFailureMessage(String msg) {
        this.failureMessage = msg;
    }
}
