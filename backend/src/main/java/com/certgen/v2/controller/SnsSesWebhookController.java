package com.certgen.v2.controller;

import com.certgen.v2.service.SnsSesWebhookService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/webhooks/sns")
public class SnsSesWebhookController {

    private static final Logger log = LoggerFactory.getLogger(SnsSesWebhookController.class);

    private final SnsSesWebhookService webhookService;

    public SnsSesWebhookController(SnsSesWebhookService webhookService) {
        this.webhookService = webhookService;
    }

    @PostMapping(
            value = "/ses",
            consumes = {MediaType.APPLICATION_JSON_VALUE, MediaType.TEXT_PLAIN_VALUE, "*/*"}
    )
    public ResponseEntity<Map<String, Object>> handleSesSnsWebhook(
            @RequestBody(required = false) String payload,
            @RequestHeader Map<String, String> headers) {

        log.debug("Received SNS webhook event. Headers count: {}", headers.size());

        if (payload == null || payload.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "ERROR",
                    "message", "Empty webhook payload"
            ));
        }

        SnsSesWebhookService.WebhookProcessResult result = webhookService.processSnsPayload(payload, headers);

        if (!result.success()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "ERROR",
                    "message", result.message()
            ));
        }

        return ResponseEntity.ok(Map.of(
                "status", "OK",
                "message", result.message(),
                "eventType", result.eventType() != null ? result.eventType() : "UNKNOWN",
                "providerMessageId", result.providerMessageId() != null ? result.providerMessageId() : ""
        ));
    }
}
