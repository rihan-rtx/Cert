package com.certgen.v2.controller;

import com.certgen.v2.service.AuthService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    public record RegisterOrgRequest(
            @NotBlank String orgName,
            @NotBlank String slug,
            @Email @NotBlank String adminEmail,
            @NotBlank String password
    ) {}

    public record LoginRequest(
            @Email @NotBlank String email,
            @NotBlank String password
    ) {}

    @PostMapping("/register-org")
    public ResponseEntity<AuthService.AuthResponse> registerOrg(@Valid @RequestBody RegisterOrgRequest req) {
        AuthService.AuthResponse response = authService.registerOrganization(
                req.orgName(), req.slug(), req.adminEmail(), req.password()
        );
        return ResponseEntity.ok(response);
    }

    @PostMapping("/login")
    public ResponseEntity<AuthService.AuthResponse> login(@Valid @RequestBody LoginRequest req) {
        AuthService.AuthResponse response = authService.loginUser(req.email(), req.password());
        return ResponseEntity.ok(response);
    }

    @PostMapping("/superadmin/login")
    public ResponseEntity<AuthService.AuthResponse> superAdminLogin(@Valid @RequestBody LoginRequest req) {
        AuthService.AuthResponse response = authService.loginSuperAdmin(req.email(), req.password());
        return ResponseEntity.ok(response);
    }
}

