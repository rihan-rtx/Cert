package com.certgen.v2.controller;

import com.certgen.v2.dto.EmailOutboxPageResponseDto;
import com.certgen.v2.security.TenantContextHolder;
import com.certgen.v2.service.EmailOutboxService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/emails")
public class EmailOutboxController {

    private final EmailOutboxService emailOutboxService;

    public EmailOutboxController(EmailOutboxService emailOutboxService) {
        this.emailOutboxService = emailOutboxService;
    }

    @GetMapping("/outbox")
    public ResponseEntity<EmailOutboxPageResponseDto> getOutbox(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false, defaultValue = "ALL") String status) {

        UUID organizationId = TenantContextHolder.getTenantId();
        if (organizationId == null) {
            return ResponseEntity.status(403).build();
        }

        EmailOutboxPageResponseDto result = emailOutboxService.getOutboxPage(organizationId, status, page, size);
        return ResponseEntity.ok(result);
    }

    @PostMapping("/outbox/{id}/retry")
    public ResponseEntity<Map<String, Object>> retryEmail(@PathVariable UUID id) {
        UUID organizationId = TenantContextHolder.getTenantId();
        if (organizationId == null) {
            return ResponseEntity.status(403).build();
        }

        boolean retried = emailOutboxService.retryOutboxTask(organizationId, id);
        if (!retried) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "ERROR",
                    "message",
                    "Email task could not be rescheduled. Ensure it belongs to your organization and is in FAILED status."));
        }

        return ResponseEntity.ok(Map.of(
                "status", "OK",
                "message", "Email task successfully rescheduled for immediate retry",
                "id", id.toString()));
    }

    @PostMapping("/outbox/{id}/cancel")
    public ResponseEntity<Map<String, Object>> cancelEmail(@PathVariable UUID id) {
        UUID organizationId = TenantContextHolder.getTenantId();
        if (organizationId == null) {
            return ResponseEntity.status(403).build();
        }

        boolean cancelled = emailOutboxService.cancelOutboxTask(organizationId, id);
        if (!cancelled) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "ERROR",
                    "message", "Email task could not be cancelled."));
        }

        return ResponseEntity.ok(Map.of(
                "status", "OK",
                "message", "Email task cancelled",
                "id", id.toString()));
    }
}
