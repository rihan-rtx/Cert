package com.certgen.v2.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

@Service
public class StaleEmailReaperJob {

    private static final Logger log = LoggerFactory.getLogger(StaleEmailReaperJob.class);

    private final EmailOutboxService emailOutboxService;
    private final boolean reaperEnabled;

    public StaleEmailReaperJob(
            EmailOutboxService emailOutboxService,
            @Value("${app.email.reaper.enabled:true}") boolean reaperEnabled) {
        this.emailOutboxService = emailOutboxService;
        this.reaperEnabled = reaperEnabled;
    }

    @Scheduled(fixedDelayString = "${app.email.reaper.interval-ms:60000}")
    public int runStaleTaskReconciliation() {
        if (!reaperEnabled) {
            return 0;
        }

        try {
            int recovered = emailOutboxService.recoverAllStaleTasks();
            if (recovered > 0) {
                log.info("StaleEmailReaperJob successfully reconciled {} stale outbox tasks", recovered);
            }
            return recovered;
        } catch (Exception ex) {
            log.error("StaleEmailReaperJob execution failed: {}", ex.getMessage(), ex);
            return 0;
        }
    }
}
