package com.certgen.v2.service;

import com.certgen.v2.dto.MfaEvaluationResult;
import com.certgen.v2.security.JwtTokenService;
import com.certgen.v2.security.TotpService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

@Service
public class PlatformAdminAuthService {

    private static final Logger log = LoggerFactory.getLogger(PlatformAdminAuthService.class);

    public static class AccountLockedException extends RuntimeException {
        private final long retryAfterSeconds;
        public AccountLockedException(String message, long retryAfterSeconds) {
            super(message);
            this.retryAfterSeconds = retryAfterSeconds;
        }
        public long getRetryAfterSeconds() { return retryAfterSeconds; }
    }

    public static class InvalidMfaCodeException extends RuntimeException {
        private final int remainingAttempts;
        public InvalidMfaCodeException(String message, int remainingAttempts) {
            super(message);
            this.remainingAttempts = remainingAttempts;
        }
        public int getRemainingAttempts() { return remainingAttempts; }
    }

    public static class TotpReplayException extends RuntimeException {
        public TotpReplayException(String message) { super(message); }
    }

    public static class AccountInactiveException extends RuntimeException {
        public AccountInactiveException(String message) { super(message); }
    }

    public record LoginResult(String preAuthToken, boolean mfaRequired, boolean mfaEnrolled, UUID adminId) {}
    public record TokenResponse(String token, String tokenType, long expiresIn) {}
    public record MfaEnrollmentResponse(String secret, String qrUri, List<String> recoveryCodes) {}

    private final JdbcTemplate superAdminJdbcTemplate;
    private final TransactionTemplate superAdminRequiresNewTxTemplate;
    private final PasswordEncoder passwordEncoder;
    private final TotpService totpService;
    private final JwtTokenService jwtTokenService;
    private final ObjectMapper objectMapper;

    public PlatformAdminAuthService(
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate superAdminJdbcTemplate,
            @Qualifier("superAdminTransactionManager") PlatformTransactionManager superAdminTransactionManager,
            PasswordEncoder passwordEncoder,
            TotpService totpService,
            JwtTokenService jwtTokenService,
            ObjectMapper objectMapper
    ) {
        this.superAdminJdbcTemplate = superAdminJdbcTemplate;
        this.passwordEncoder = passwordEncoder;
        this.totpService = totpService;
        this.jwtTokenService = jwtTokenService;
        this.objectMapper = objectMapper;

        this.superAdminRequiresNewTxTemplate = new TransactionTemplate(superAdminTransactionManager);
        this.superAdminRequiresNewTxTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.superAdminRequiresNewTxTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    /**
     * Stage 1: Primary password authentication.
     * Evaluates password brute-force lockout under SELECT FOR UPDATE with clock_timestamp().
     * On success, generates a short-lived pre-auth token (mfa_verified=false).
     */
    public LoginResult initiateLogin(String email, String rawPassword) {
        return superAdminRequiresNewTxTemplate.execute(status -> {
            String selectSql = """
                SELECT id, email, password_hash, is_active, mfa_secret, login_lockout_until, failed_login_attempts, token_version
                FROM platform_admins
                WHERE email = ?
                FOR UPDATE
                """;
            List<Map<String, Object>> rows = superAdminJdbcTemplate.queryForList(selectSql, email);
            if (rows.isEmpty()) {
                throw new IllegalArgumentException("Invalid platform admin credentials");
            }

            Map<String, Object> admin = rows.get(0);
            UUID adminId = (UUID) admin.get("id");

            boolean isActive = Boolean.TRUE.equals(admin.get("is_active"));
            if (!isActive) {
                throw new AccountInactiveException("Platform administrator account is inactive");
            }

            Instant lockedNow = superAdminJdbcTemplate.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant();

            Timestamp lockoutUntilTs = (Timestamp) admin.get("login_lockout_until");
            Instant lockoutUntil = lockoutUntilTs != null ? lockoutUntilTs.toInstant() : null;

            if (lockoutUntil != null && lockoutUntil.isAfter(lockedNow)) {
                long retryAfter = Math.max(1, Duration.between(lockedNow, lockoutUntil).getSeconds());
                throw new AccountLockedException("Account temporarily locked due to failed logins. Retry after " + retryAfter + " seconds.", retryAfter);
            }

            int currentFailures = (lockoutUntil != null && !lockoutUntil.isAfter(lockedNow))
                    ? 0
                    : ((Number) admin.get("failed_login_attempts")).intValue();

            String passwordHash = (String) admin.get("password_hash");
            if (!passwordEncoder.matches(rawPassword, passwordHash)) {
                int newFailures = currentFailures + 1;
                if (newFailures >= 5) {
                    superAdminJdbcTemplate.update("""
                        UPDATE platform_admins
                        SET failed_login_attempts = ?,
                            login_lockout_until = clock_timestamp() + INTERVAL '15 minutes'
                        WHERE id = ?
                        """, newFailures, adminId);
                    throw new AccountLockedException("Too many failed login attempts. Account locked for 15 minutes.", 900);
                } else {
                    superAdminJdbcTemplate.update("""
                        UPDATE platform_admins
                        SET failed_login_attempts = ?,
                            login_lockout_until = NULL
                        WHERE id = ?
                        """, newFailures, adminId);
                    int remaining = 5 - newFailures;
                    throw new IllegalArgumentException("Invalid platform admin credentials. " + remaining + " attempts remaining before lockout.");
                }
            }

            // Password matches: clear failures and lockout
            superAdminJdbcTemplate.update("""
                UPDATE platform_admins
                SET failed_login_attempts = 0,
                    login_lockout_until = NULL
                WHERE id = ?
                """, adminId);

            String mfaSecret = (String) admin.get("mfa_secret");
            int tokenVersion = ((Number) admin.get("token_version")).intValue();

            String preAuthToken = jwtTokenService.generatePreAuthToken(adminId, email, tokenVersion);
            return new LoginResult(preAuthToken, true, mfaSecret != null && !mfaSecret.isBlank(), adminId);
        });
    }

    /**
     * Stage 2: Second-factor TOTP authentication.
     * Evaluates under SELECT FOR UPDATE and clock_timestamp().
     * Guarantees failure persistence before HTTP exception response.
     */
    public TokenResponse completeMfaAuthentication(UUID adminId, String totpCode) {
        MfaEvaluationResult eval = superAdminRequiresNewTxTemplate.execute(status -> {
            String selectSql = """
                SELECT id, email, is_active, mfa_secret, mfa_lockout_until, failed_mfa_attempts, last_totp_timestep, token_version
                FROM platform_admins
                WHERE id = ?
                FOR UPDATE
                """;
            List<Map<String, Object>> rows = superAdminJdbcTemplate.queryForList(selectSql, adminId);
            if (rows.isEmpty()) {
                return MfaEvaluationResult.inactive(adminId);
            }

            Map<String, Object> admin = rows.get(0);
            boolean isActive = Boolean.TRUE.equals(admin.get("is_active"));
            if (!isActive) {
                return MfaEvaluationResult.inactive(adminId);
            }

            Instant lockedNow = superAdminJdbcTemplate.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant();

            Timestamp lockoutUntilTs = (Timestamp) admin.get("mfa_lockout_until");
            Instant lockoutUntil = lockoutUntilTs != null ? lockoutUntilTs.toInstant() : null;

            if (lockoutUntil != null && lockoutUntil.isAfter(lockedNow)) {
                return MfaEvaluationResult.activeLockout(adminId, lockoutUntil);
            }

            int currentFailures = (lockoutUntil != null && !lockoutUntil.isAfter(lockedNow))
                    ? 0
                    : ((Number) admin.get("failed_mfa_attempts")).intValue();

            String mfaSecret = (String) admin.get("mfa_secret");
            if (mfaSecret == null || mfaSecret.isBlank()) {
                throw new IllegalStateException("MFA not enrolled for platform administrator. Complete enrollment first.");
            }

            Long matchedTimestep = totpService.verifyCodeAndGetTimestep(mfaSecret, totpCode);

            // Subcase A: Invalid code
            if (matchedTimestep == null) {
                int newFailures = currentFailures + 1;
                Instant newLockout = null;
                if (newFailures >= 5) {
                    superAdminJdbcTemplate.update("""
                        UPDATE platform_admins
                        SET failed_mfa_attempts = ?,
                            mfa_lockout_until = clock_timestamp() + INTERVAL '15 minutes'
                        WHERE id = ?
                        """, newFailures, adminId);
                    newLockout = lockedNow.plus(Duration.ofMinutes(15));
                } else {
                    superAdminJdbcTemplate.update("""
                        UPDATE platform_admins
                        SET failed_mfa_attempts = ?,
                            mfa_lockout_until = NULL
                        WHERE id = ?
                        """, newFailures, adminId);
                }
                return MfaEvaluationResult.invalidCode(adminId, newFailures, newLockout);
            }

            // Subcase B: Replay check
            Long lastTimestep = admin.get("last_totp_timestep") != null
                    ? ((Number) admin.get("last_totp_timestep")).longValue()
                    : null;

            if (lastTimestep != null && matchedTimestep <= lastTimestep) {
                // Replay detected: do NOT increment failure counter to prevent DoS
                if (lockoutUntil != null) {
                    superAdminJdbcTemplate.update("UPDATE platform_admins SET failed_mfa_attempts = 0, mfa_lockout_until = NULL WHERE id = ?", adminId);
                }
                return MfaEvaluationResult.replay(adminId);
            }

            // Subcase C: Success
            superAdminJdbcTemplate.update("""
                UPDATE platform_admins
                SET last_totp_timestep = ?,
                    failed_mfa_attempts = 0,
                    mfa_lockout_until = NULL,
                    last_login_at = NOW()
                WHERE id = ?
                """, matchedTimestep, adminId);

            return MfaEvaluationResult.success(adminId, matchedTimestep);
        });

        // Translate committed result to domain exceptions or token response
        return switch (eval.status()) {
            case SUCCESS -> {
                Map<String, Object> admin = superAdminJdbcTemplate.queryForMap(
                        "SELECT email, token_version FROM platform_admins WHERE id = ?", adminId);
                String email = (String) admin.get("email");
                int tokenVersion = ((Number) admin.get("token_version")).intValue();
                String jwt = jwtTokenService.generateMfaVerifiedSuperAdminToken(adminId, email, tokenVersion);
                yield new TokenResponse(jwt, "Bearer", 86400);
            }
            case INVALID_CODE -> {
                if (eval.lockoutUntil() != null) {
                    throw new AccountLockedException("Too many failed MFA attempts. Account locked for 15 minutes.", 900);
                }
                throw new InvalidMfaCodeException("Invalid MFA code. " + eval.remainingAttempts() + " attempts remaining before lockout.", eval.remainingAttempts());
            }
            case ACTIVE_LOCKOUT -> {
                long retryAfter = Math.max(1, Duration.between(Instant.now(), eval.lockoutUntil()).getSeconds());
                throw new AccountLockedException("Account temporarily locked. Retry after " + retryAfter + " seconds.", retryAfter);
            }
            case REPLAY_DETECTED -> throw new TotpReplayException("TOTP code has already been consumed. Please wait for the next time-step.");
            case ACCOUNT_INACTIVE -> throw new AccountInactiveException("Platform administrator account is inactive.");
        };
    }

    /**
     * Initiates MFA enrollment by generating secret, recovery codes, and OTP Auth URI.
     */
    public MfaEnrollmentResponse initiateMfaEnrollment(UUID adminId) {
        String secret = totpService.generateSecret();
        List<String> recoveryCodes = totpService.generateRecoveryCodes(8);
        String qrUri = String.format("otpauth://totp/CertGen:superadmin?secret=%s&issuer=CertGen", secret);
        return new MfaEnrollmentResponse(secret, qrUri, recoveryCodes);
    }

    /**
     * Confirms MFA enrollment after validating initial code.
     */
    public TokenResponse confirmMfaEnrollment(UUID adminId, String secret, String code, List<String> recoveryCodes) {
        return superAdminRequiresNewTxTemplate.execute(status -> {
            Long matchedTimestep = totpService.verifyCodeAndGetTimestep(secret, code);
            if (matchedTimestep == null) {
                throw new InvalidMfaCodeException("Invalid verification code for enrollment confirmation", 0);
            }

            List<String> hashedCodes = totpService.hashRecoveryCodes(recoveryCodes, passwordEncoder);
            String recoveryJson;
            try {
                recoveryJson = objectMapper.writeValueAsString(hashedCodes);
            } catch (Exception e) {
                throw new IllegalStateException("Failed to serialize recovery codes", e);
            }

            superAdminJdbcTemplate.update("""
                UPDATE platform_admins
                SET mfa_secret = ?,
                    recovery_codes_json = ?::jsonb,
                    last_totp_timestep = ?,
                    failed_mfa_attempts = 0,
                    mfa_lockout_until = NULL,
                    last_login_at = NOW()
                WHERE id = ?
                """, secret, recoveryJson, matchedTimestep, adminId);

            Map<String, Object> admin = superAdminJdbcTemplate.queryForMap(
                    "SELECT email, token_version FROM platform_admins WHERE id = ?", adminId);
            String email = (String) admin.get("email");
            int tokenVersion = ((Number) admin.get("token_version")).intValue();

            String jwt = jwtTokenService.generateMfaVerifiedSuperAdminToken(adminId, email, tokenVersion);
            return new TokenResponse(jwt, "Bearer", 86400);
        });
    }

    /**
     * Consumes a single recovery code for emergency login.
     */
    public TokenResponse consumeRecoveryCode(UUID adminId, String recoveryCode) {
        return superAdminRequiresNewTxTemplate.execute(status -> {
            String selectSql = "SELECT id, email, is_active, mfa_lockout_until, failed_mfa_attempts, recovery_codes_json, token_version FROM platform_admins WHERE id = ? FOR UPDATE";
            Map<String, Object> admin = superAdminJdbcTemplate.queryForMap(selectSql, adminId);

            Instant lockedNow = superAdminJdbcTemplate.queryForObject("SELECT clock_timestamp()", Timestamp.class).toInstant();
            Timestamp lockoutUntilTs = (Timestamp) admin.get("mfa_lockout_until");
            if (lockoutUntilTs != null && lockoutUntilTs.toInstant().isAfter(lockedNow)) {
                long retryAfter = Math.max(1, Duration.between(lockedNow, lockoutUntilTs.toInstant()).getSeconds());
                throw new AccountLockedException("Account temporarily locked. Retry after " + retryAfter + " seconds.", retryAfter);
            }

            String recoveryJson = (String) admin.get("recovery_codes_json");
            List<String> hashes = new ArrayList<>();
            if (recoveryJson != null) {
                try {
                    hashes = objectMapper.readValue(recoveryJson, new TypeReference<List<String>>() {});
                } catch (Exception ignored) {}
            }

            String matchedHash = null;
            for (String hash : hashes) {
                if (passwordEncoder.matches(recoveryCode.trim(), hash)) {
                    matchedHash = hash;
                    break;
                }
            }

            if (matchedHash == null) {
                int failures = ((Number) admin.get("failed_mfa_attempts")).intValue() + 1;
                if (failures >= 5) {
                    superAdminJdbcTemplate.update("""
                        UPDATE platform_admins
                        SET failed_mfa_attempts = ?,
                            mfa_lockout_until = clock_timestamp() + INTERVAL '15 minutes'
                        WHERE id = ?
                        """, failures, adminId);
                    throw new AccountLockedException("Too many failed recovery code attempts. Account locked for 15 minutes.", 900);
                } else {
                    superAdminJdbcTemplate.update("UPDATE platform_admins SET failed_mfa_attempts = ? WHERE id = ?", failures, adminId);
                    throw new InvalidMfaCodeException("Invalid recovery code. " + (5 - failures) + " attempts remaining.", 5 - failures);
                }
            }

            // Match found: consume code atomically
            hashes.remove(matchedHash);
            String updatedJson;
            try {
                updatedJson = objectMapper.writeValueAsString(hashes);
            } catch (Exception e) {
                throw new IllegalStateException("Failed to serialize updated recovery codes", e);
            }

            superAdminJdbcTemplate.update("""
                UPDATE platform_admins
                SET recovery_codes_json = ?::jsonb,
                    failed_mfa_attempts = 0,
                    mfa_lockout_until = NULL,
                    last_login_at = NOW()
                WHERE id = ?
                """, updatedJson, adminId);

            String email = (String) admin.get("email");
            int tokenVersion = ((Number) admin.get("token_version")).intValue();
            String jwt = jwtTokenService.generateMfaVerifiedSuperAdminToken(adminId, email, tokenVersion);
            return new TokenResponse(jwt, "Bearer", 86400);
        });
    }

    /**
     * Revokes all active tokens for the specified platform administrator.
     */
    public void revokeAdminTokens(UUID adminId) {
        superAdminRequiresNewTxTemplate.execute(status -> {
            superAdminJdbcTemplate.update("UPDATE platform_admins SET token_version = token_version + 1 WHERE id = ?", adminId);
            return null;
        });
    }

    /**
     * Helper to retrieve current token version for validation.
     * Returns active token_version, -1 if deactivated, or null if admin record does not exist.
     */
    public Integer getActiveTokenVersion(UUID adminId) {
        try {
            Map<String, Object> admin = superAdminJdbcTemplate.queryForMap(
                    "SELECT is_active, token_version FROM platform_admins WHERE id = ?",
                    adminId
            );
            Boolean isActive = (Boolean) admin.get("is_active");
            if (!Boolean.TRUE.equals(isActive)) {
                return -1; // Explicitly deactivated
            }
            return ((Number) admin.get("token_version")).intValue();
        } catch (Exception e) {
            return null;
        }
    }
}
