package com.certgen.v2.controller;

import com.certgen.v2.security.TenantContextHolder;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class TestProtectedControllers {

    @GetMapping("/api/superadmin/metrics")
    public ResponseEntity<Map<String, Object>> getSuperAdminMetrics() {
        return ResponseEntity.ok(Map.of(
                "status", "SUCCESS",
                "scope", "PLATFORM_GLOBAL",
                "isSuperAdminContext", TenantContextHolder.isSuperAdmin()
        ));
    }

    @GetMapping("/api/v1/admin/settings")
    public ResponseEntity<Map<String, Object>> getOrgAdminSettings() {
        return ResponseEntity.ok(Map.of(
                "status", "SUCCESS",
                "roleRequired", "ORG_ADMIN",
                "tenantId", String.valueOf(TenantContextHolder.getTenantId())
        ));
    }

    @GetMapping("/api/v1/issuer/tasks")
    public ResponseEntity<Map<String, Object>> getIssuerTasks() {
        return ResponseEntity.ok(Map.of(
                "status", "SUCCESS",
                "roleRequired", "ISSUER_OR_ADMIN",
                "tenantId", String.valueOf(TenantContextHolder.getTenantId())
        ));
    }
}

