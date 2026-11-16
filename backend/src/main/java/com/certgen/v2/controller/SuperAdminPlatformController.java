package com.certgen.v2.controller;

import com.certgen.v2.dto.AuditLogPageResponseDto;
import com.certgen.v2.dto.PlatformOverviewDto;
import com.certgen.v2.service.AuditLogService;
import com.certgen.v2.service.SuperAdminOrganizationService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/superadmin/platform")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class SuperAdminPlatformController {

    private final SuperAdminOrganizationService organizationService;
    private final AuditLogService auditLogService;

    public SuperAdminPlatformController(
            SuperAdminOrganizationService organizationService,
            AuditLogService auditLogService) {
        this.organizationService = organizationService;
        this.auditLogService = auditLogService;
    }

    @GetMapping("/overview")
    public ResponseEntity<PlatformOverviewDto> getPlatformOverview() {
        PlatformOverviewDto overview = organizationService.getPlatformOverview();
        return ResponseEntity.ok(overview);
    }

    @GetMapping("/audit-logs")
    public ResponseEntity<AuditLogPageResponseDto> getAuditLogs(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) UUID organizationId,
            @RequestParam(required = false) String action,
            @RequestParam(required = false) String actorType) {

        AuditLogPageResponseDto logs = auditLogService.queryPlatformAuditLogs(page, size, organizationId, action, actorType);
        return ResponseEntity.ok(logs);
    }
}
