package com.certgen.v2.controller;

import com.certgen.v2.dto.*;
import com.certgen.v2.service.SuperAdminOrganizationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/superadmin/organizations")
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class SuperAdminOrganizationController {

    private final SuperAdminOrganizationService organizationService;

    public SuperAdminOrganizationController(SuperAdminOrganizationService organizationService) {
        this.organizationService = organizationService;
    }

    @PostMapping
    public ResponseEntity<OrganizationResponseDto> createOrganization(
            @Valid @RequestBody OrganizationCreateRequestDto req,
            Authentication authentication,
            HttpServletRequest request) throws Exception {

        UUID superAdminId = extractUserId(authentication);
        String ipAddress = request.getRemoteAddr();

        OrganizationResponseDto response = organizationService.createOrganization(req, superAdminId, ipAddress);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ResponseEntity<OrganizationPageResponseDto> listOrganizations(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false, defaultValue = "ALL") String status,
            @RequestParam(required = false) String search) {

        OrganizationPageResponseDto response = organizationService.listOrganizations(page, size, status, search);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{id}")
    public ResponseEntity<OrganizationResponseDto> getOrganization(@PathVariable UUID id) {
        OrganizationResponseDto response = organizationService.getOrganizationDetails(id);
        return ResponseEntity.ok(response);
    }

    @PutMapping("/{id}")
    public ResponseEntity<OrganizationResponseDto> updateOrganization(
            @PathVariable UUID id,
            @RequestBody OrganizationUpdateRequestDto req,
            Authentication authentication,
            HttpServletRequest request) throws Exception {

        UUID superAdminId = extractUserId(authentication);
        String ipAddress = request.getRemoteAddr();

        OrganizationResponseDto response = organizationService.updateOrganization(id, req, superAdminId, ipAddress);
        return ResponseEntity.ok(response);
    }

    @PutMapping("/{id}/status")
    public ResponseEntity<OrganizationResponseDto> updateOrganizationStatus(
            @PathVariable UUID id,
            @Valid @RequestBody OrganizationStatusUpdateRequestDto req,
            Authentication authentication,
            HttpServletRequest request) {

        UUID superAdminId = extractUserId(authentication);
        String ipAddress = request.getRemoteAddr();

        OrganizationResponseDto response = organizationService.updateOrganizationStatus(id, req, superAdminId, ipAddress);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{id}/users")
    public ResponseEntity<List<OrganizationUserDto>> listOrganizationUsers(@PathVariable UUID id) {
        List<OrganizationUserDto> response = organizationService.listOrganizationUsers(id);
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
