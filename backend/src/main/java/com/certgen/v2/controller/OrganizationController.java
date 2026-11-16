package com.certgen.v2.controller;

import com.certgen.v2.dto.OrganizationResponseDto;
import com.certgen.v2.dto.OrganizationUpdateRequestDto;
import com.certgen.v2.security.TenantContextHolder;
import com.certgen.v2.service.OrganizationTenantService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/orgs")
public class OrganizationController {

    private final OrganizationTenantService organizationTenantService;

    public OrganizationController(OrganizationTenantService organizationTenantService) {
        this.organizationTenantService = organizationTenantService;
    }

    @GetMapping({"/current", "/me"})
    public ResponseEntity<OrganizationResponseDto> getCurrentOrganization() {
        UUID organizationId = TenantContextHolder.getTenantId();
        if (organizationId == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        OrganizationResponseDto response = organizationTenantService.getOrganization(organizationId);
        return ResponseEntity.ok(response);
    }

    @PutMapping({"/current", "/me"})
    @PreAuthorize("hasRole('ORG_ADMIN')")
    public ResponseEntity<OrganizationResponseDto> updateCurrentOrganization(
            @RequestBody OrganizationUpdateRequestDto req,
            Authentication authentication,
            HttpServletRequest request) throws Exception {

        UUID organizationId = TenantContextHolder.getTenantId();
        if (organizationId == null) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        UUID userId = extractUserId(authentication);
        String ipAddress = request.getRemoteAddr();

        OrganizationResponseDto response = organizationTenantService.updateOrganization(
                organizationId, req, userId, ipAddress
        );
        return ResponseEntity.ok(response);
    }

    private UUID extractUserId(Authentication authentication) {
        if (authentication != null && authentication.getName() != null) {
            try {
                return UUID.fromString(authentication.getName());
            } catch (Exception ignored) {}
        }
        return null;
    }
}
