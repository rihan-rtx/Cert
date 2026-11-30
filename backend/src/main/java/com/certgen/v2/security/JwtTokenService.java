package com.certgen.v2.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

@Service
public class JwtTokenService {

    private final SecretKey key;
    private final long expirationMs;

    public JwtTokenService(
            @Value("${app.jwt.secret:}") String secret,
            @Value("${app.jwt.expiration-ms:86400000}") long expirationMs) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expirationMs = expirationMs;
    }

    public String generateTenantToken(UUID userId, UUID organizationId, String email, String role) {
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + expirationMs);

        return Jwts.builder()
                .subject(userId.toString())
                .claim("email", email)
                .claim("organizationId", organizationId != null ? organizationId.toString() : null)
                .claim("role", role)
                .issuedAt(now)
                .expiration(expiryDate)
                .signWith(key)
                .compact();
    }

    /**
     * Generates a short-lived pre-authentication token for Stage 1 super-admin
     * login.
     * Restricted to MFA verification and enrollment endpoints.
     */
    public String generatePreAuthToken(UUID adminId, String email, int tokenVersion) {
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + 300_000); // 5 minutes TTL

        return Jwts.builder()
                .subject(adminId.toString())
                .claim("email", email)
                .claim("role", "PRE_AUTH_SUPER_ADMIN")
                .claim("mfa_verified", false)
                .claim("token_version", tokenVersion)
                .issuedAt(now)
                .expiration(expiryDate)
                .signWith(key)
                .compact();
    }

    /**
     * Internal factory method callable upon successful MFA completion.
     * Accessible by PlatformAdminAuthService to mint verified tokens.
     */
    public String generateMfaVerifiedSuperAdminToken(UUID adminId, String email, int tokenVersion) {
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + expirationMs);

        return Jwts.builder()
                .subject(adminId.toString())
                .claim("email", email)
                .claim("role", "SUPER_ADMIN")
                .claim("mfa_verified", true)
                .claim("token_version", tokenVersion)
                .issuedAt(now)
                .expiration(expiryDate)
                .signWith(key)
                .compact();
    }

    public Claims validateAndExtractClaims(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }
}
