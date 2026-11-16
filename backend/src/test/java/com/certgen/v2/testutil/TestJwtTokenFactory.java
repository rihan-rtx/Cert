package com.certgen.v2.testutil;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.UUID;

/**
 * Isolated Test JWT Token Factory for generating test tokens.
 * Resides exclusively in src/test/java to prevent production MFA bypass.
 */
public class TestJwtTokenFactory {

    private static final String TEST_SECRET = "supersecretjwtkeythatisatleast256bitslongforhs256signatureverification1234";
    private static final SecretKey KEY = Keys.hmacShaKeyFor(TEST_SECRET.getBytes(StandardCharsets.UTF_8));
    private static final long EXPIRATION_MS = 3600_000; // 1 hour

    public static String createSuperAdminToken(UUID adminId, String email, int tokenVersion, boolean mfaVerified) {
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + EXPIRATION_MS);

        return Jwts.builder()
                .subject(adminId.toString())
                .claim("email", email)
                .claim("role", mfaVerified ? "SUPER_ADMIN" : "PRE_AUTH_SUPER_ADMIN")
                .claim("mfa_verified", mfaVerified)
                .claim("token_version", tokenVersion)
                .issuedAt(now)
                .expiration(expiryDate)
                .signWith(KEY)
                .compact();
    }

    public static String createSuperAdminToken(UUID adminId, String email) {
        return createSuperAdminToken(adminId, email, 1, true);
    }

    public static String createPreAuthToken(UUID adminId, String email, int tokenVersion) {
        return createSuperAdminToken(adminId, email, tokenVersion, false);
    }

    public static String createExpiredSuperAdminToken(UUID adminId, String email) {
        Date now = new Date();
        Date expiredDate = new Date(now.getTime() - 10_000); // Expired 10 seconds ago

        return Jwts.builder()
                .subject(adminId.toString())
                .claim("email", email)
                .claim("role", "SUPER_ADMIN")
                .claim("mfa_verified", true)
                .claim("token_version", 1)
                .issuedAt(new Date(now.getTime() - 20_000))
                .expiration(expiredDate)
                .signWith(KEY)
                .compact();
    }

    public static String createTenantToken(UUID userId, UUID orgId, String role) {
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + EXPIRATION_MS);

        return Jwts.builder()
                .subject(userId.toString())
                .claim("email", "user@test.org")
                .claim("role", role)
                .claim("organizationId", orgId.toString())
                .issuedAt(now)
                .expiration(expiryDate)
                .signWith(KEY)
                .compact();
    }
}
