package com.certgen.v2.controller;

import com.certgen.v2.security.TrustedProxyValidator;
import com.certgen.v2.service.CertificateIssuanceService;
import com.certgen.v2.service.OrganizationLifecycleService;
import com.certgen.v2.service.PlatformAdminAuthService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.HashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(CertificateIssuanceService.DuplicateCertificateException.class)
    public ResponseEntity<Map<String, String>> handleDuplicateCertificate(CertificateIssuanceService.DuplicateCertificateException e) {
        log.warn("Duplicate certificate rejected: {}", e.getMessage());
        Map<String, String> response = new HashMap<>();
        response.put("error", e.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT).body(response);
    }

    @ExceptionHandler(com.certgen.v2.service.WalletService.InsufficientFundsException.class)
    public ResponseEntity<Map<String, String>> handleInsufficientFunds(com.certgen.v2.service.WalletService.InsufficientFundsException e) {
        log.warn("Insufficient funds for credit operation: {}", e.getMessage());
        Map<String, String> response = new HashMap<>();
        response.put("error", e.getMessage());
        return ResponseEntity.status(HttpStatus.PAYMENT_REQUIRED).body(response);
    }

    @ExceptionHandler(OrganizationLifecycleService.OrganizationSuspendedException.class)
    public ResponseEntity<Map<String, String>> handleOrganizationSuspended(OrganizationLifecycleService.OrganizationSuspendedException e) {
        log.warn("Organization suspended: {}", e.getMessage());
        Map<String, String> response = new HashMap<>();
        response.put("error", "Organization Suspended");
        response.put("message", e.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(response);
    }

    @ExceptionHandler(OrganizationLifecycleService.OrganizationArchivedException.class)
    public ResponseEntity<Map<String, String>> handleOrganizationArchived(OrganizationLifecycleService.OrganizationArchivedException e) {
        log.warn("Organization archived: {}", e.getMessage());
        Map<String, String> response = new HashMap<>();
        response.put("error", "Organization Archived");
        response.put("message", e.getMessage());
        return ResponseEntity.status(HttpStatus.GONE).body(response);
    }

    @ExceptionHandler(PlatformAdminAuthService.AccountLockedException.class)
    public ResponseEntity<Map<String, Object>> handleAccountLocked(PlatformAdminAuthService.AccountLockedException e) {
        log.warn("Account locked: {}", e.getMessage());
        Map<String, Object> response = new HashMap<>();
        response.put("error", "Account Locked");
        response.put("message", e.getMessage());
        response.put("retryAfterSeconds", e.getRetryAfterSeconds());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(e.getRetryAfterSeconds()))
                .body(response);
    }

    @ExceptionHandler(PlatformAdminAuthService.InvalidMfaCodeException.class)
    public ResponseEntity<Map<String, Object>> handleInvalidMfaCode(PlatformAdminAuthService.InvalidMfaCodeException e) {
        log.warn("Invalid MFA code: {}", e.getMessage());
        Map<String, Object> response = new HashMap<>();
        response.put("error", "Invalid MFA Code");
        response.put("message", e.getMessage());
        response.put("remainingAttempts", e.getRemainingAttempts());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(response);
    }

    @ExceptionHandler(PlatformAdminAuthService.TotpReplayException.class)
    public ResponseEntity<Map<String, String>> handleTotpReplay(PlatformAdminAuthService.TotpReplayException e) {
        log.warn("TOTP code replay rejected: {}", e.getMessage());
        Map<String, String> response = new HashMap<>();
        response.put("error", "TOTP Code Already Consumed");
        response.put("message", e.getMessage());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(response);
    }

    @ExceptionHandler(PlatformAdminAuthService.AccountInactiveException.class)
    public ResponseEntity<Map<String, String>> handleAccountInactive(PlatformAdminAuthService.AccountInactiveException e) {
        log.warn("Account inactive: {}", e.getMessage());
        Map<String, String> response = new HashMap<>();
        response.put("error", "Account Inactive");
        response.put("message", e.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(response);
    }

    @ExceptionHandler(TrustedProxyValidator.MalformedForwardedHeaderException.class)
    public ResponseEntity<Map<String, String>> handleMalformedHeader(TrustedProxyValidator.MalformedForwardedHeaderException e) {
        log.warn("Malformed proxy header: {}", e.getMessage());
        Map<String, String> response = new HashMap<>();
        response.put("error", "Bad Request");
        response.put("message", e.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
    }

    @ExceptionHandler({IllegalArgumentException.class, IllegalStateException.class})
    public ResponseEntity<Map<String, String>> handleClientException(RuntimeException e) {
        log.warn("Client exception: {}", e.getMessage());
        HttpStatus status = (e.getMessage() != null && e.getMessage().toLowerCase().contains("not found"))
                ? HttpStatus.NOT_FOUND
                : HttpStatus.BAD_REQUEST;

        Map<String, String> response = new HashMap<>();
        response.put("error", e.getMessage());
        return ResponseEntity.status(status).body(response);
    }

    @ExceptionHandler(SecurityException.class)
    public ResponseEntity<Map<String, String>> handleSecurityException(SecurityException e) {
        log.warn("Security exception: {}", e.getMessage());
        Map<String, String> response = new HashMap<>();
        response.put("error", e.getMessage());
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(response);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidationException(MethodArgumentNotValidException e) {
        Map<String, Object> response = new HashMap<>();
        response.put("error", "Validation failed");
        Map<String, String> errors = new HashMap<>();
        e.getBindingResult().getFieldErrors().forEach(fe ->
                errors.put(fe.getField(), fe.getDefaultMessage())
        );
        response.put("fieldErrors", errors);
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> handleGenericException(Exception e) {
        log.error("Unhandled exception: ", e);
        Map<String, String> response = new HashMap<>();
        response.put("error", e.getMessage() != null ? e.getMessage() : "Internal server error");
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
    }
}
