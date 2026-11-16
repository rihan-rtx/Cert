package com.certgen.v2.controller;

import com.certgen.v2.security.JwtTokenService;
import com.certgen.v2.service.PlatformAdminAuthService;
import io.jsonwebtoken.Claims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/platform-admin/auth")
public class PlatformAdminAuthController {

    private final PlatformAdminAuthService platformAdminAuthService;
    private final JwtTokenService jwtTokenService;

    public PlatformAdminAuthController(PlatformAdminAuthService platformAdminAuthService, JwtTokenService jwtTokenService) {
        this.platformAdminAuthService = platformAdminAuthService;
        this.jwtTokenService = jwtTokenService;
    }

    public record AdminLoginRequest(@Email @NotBlank String email, @NotBlank String password) {}
    public record MfaVerifyRequest(@NotBlank String code) {}
    public record MfaConfirmRequest(@NotBlank String secret, @NotBlank String code, List<String> recoveryCodes) {}
    public record MfaRecoveryRequest(@NotBlank String recoveryCode) {}

    @PostMapping("/login")
    public ResponseEntity<PlatformAdminAuthService.LoginResult> login(@Valid @RequestBody AdminLoginRequest req) {
        PlatformAdminAuthService.LoginResult result = platformAdminAuthService.initiateLogin(req.email(), req.password());
        return ResponseEntity.ok(result);
    }

    @PostMapping("/mfa")
    public ResponseEntity<PlatformAdminAuthService.TokenResponse> verifyMfa(
            @Valid @RequestBody MfaVerifyRequest req,
            HttpServletRequest request
    ) {
        UUID adminId = resolveAdminIdFromToken(request);
        PlatformAdminAuthService.TokenResponse tokenResponse = platformAdminAuthService.completeMfaAuthentication(adminId, req.code());
        return ResponseEntity.ok(tokenResponse);
    }

    @PostMapping("/mfa/enroll")
    public ResponseEntity<PlatformAdminAuthService.MfaEnrollmentResponse> initiateEnroll(HttpServletRequest request) {
        UUID adminId = resolveAdminIdFromToken(request);
        PlatformAdminAuthService.MfaEnrollmentResponse response = platformAdminAuthService.initiateMfaEnrollment(adminId);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/mfa/enroll/confirm")
    public ResponseEntity<PlatformAdminAuthService.TokenResponse> confirmEnroll(
            @Valid @RequestBody MfaConfirmRequest req,
            HttpServletRequest request
    ) {
        UUID adminId = resolveAdminIdFromToken(request);
        PlatformAdminAuthService.TokenResponse response = platformAdminAuthService.confirmMfaEnrollment(
                adminId, req.secret(), req.code(), req.recoveryCodes()
        );
        return ResponseEntity.ok(response);
    }

    @PostMapping("/mfa/recovery")
    public ResponseEntity<PlatformAdminAuthService.TokenResponse> recoverMfa(
            @Valid @RequestBody MfaRecoveryRequest req,
            HttpServletRequest request
    ) {
        UUID adminId = resolveAdminIdFromToken(request);
        PlatformAdminAuthService.TokenResponse response = platformAdminAuthService.consumeRecoveryCode(adminId, req.recoveryCode());
        return ResponseEntity.ok(response);
    }

    @PostMapping("/revoke")
    public ResponseEntity<Map<String, String>> revokeTokens(HttpServletRequest request) {
        UUID adminId = resolveAdminIdFromToken(request);
        platformAdminAuthService.revokeAdminTokens(adminId);
        return ResponseEntity.ok(Map.of("message", "All active tokens revoked successfully"));
    }

    private UUID resolveAdminIdFromToken(HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getName() != null && !"anonymousUser".equals(auth.getName())) {
            try {
                return UUID.fromString(auth.getName());
            } catch (IllegalArgumentException ignored) {}
        }

        String bearer = request.getHeader("Authorization");
        if (bearer != null && bearer.startsWith("Bearer ")) {
            String token = bearer.substring(7);
            Claims claims = jwtTokenService.validateAndExtractClaims(token);
            return UUID.fromString(claims.getSubject());
        }

        throw new SecurityException("Missing or invalid authorization token for platform administrator");
    }
}
