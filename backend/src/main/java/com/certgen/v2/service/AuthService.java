package com.certgen.v2.service;

import com.certgen.v2.security.JwtTokenService;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.UUID;

@Service
public class AuthService {

    private final JdbcTemplate superAdminJdbcTemplate;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenService jwtTokenService;

    public AuthService(
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate superAdminJdbcTemplate,
            PasswordEncoder passwordEncoder,
            JwtTokenService jwtTokenService) {
        this.superAdminJdbcTemplate = superAdminJdbcTemplate;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenService = jwtTokenService;
    }

    public record AuthResponse(
            String token,
            UUID userId,
            UUID organizationId,
            String email,
            String role
    ) {}

    /**
     * Registers a new tenant organization along with its wallet and initial ORG_ADMIN user.
     */
    @Transactional
    public AuthResponse registerOrganization(String orgName, String slug, String adminEmail, String rawPassword) {
        UUID orgId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();

        // 1. Create Organization
        superAdminJdbcTemplate.update(
                "INSERT INTO organizations (id, name, slug, status, settings_json) VALUES (?, ?, ?, 'ACTIVE', '{}'::jsonb)",
                orgId, orgName, slug
        );

        // 2. Initialize Organization Wallet
        superAdminJdbcTemplate.update(
                "INSERT INTO wallets (id, organization_id, available_balance, reserved_balance) VALUES (?, ?, 0.00, 0.00)",
                walletId, orgId
        );

        // 3. Create Tenant Admin User
        String passwordHash = passwordEncoder.encode(rawPassword);
        superAdminJdbcTemplate.update(
                "INSERT INTO users (id, organization_id, email, password_hash, role, status) VALUES (?, ?, ?, ?, 'ORG_ADMIN', 'ACTIVE')",
                userId, orgId, adminEmail, passwordHash
        );

        // 4. Generate JWT
        String token = jwtTokenService.generateTenantToken(userId, orgId, adminEmail, "ORG_ADMIN");
        return new AuthResponse(token, userId, orgId, adminEmail, "ORG_ADMIN");
    }

    /**
     * Authenticates a tenant workspace user (ORG_ADMIN or ISSUER).
     */
    @Transactional
    public AuthResponse loginUser(String email, String rawPassword) {
        Map<String, Object> user;
        try {
            user = superAdminJdbcTemplate.queryForMap(
                    "SELECT id, organization_id, password_hash, role, status FROM users WHERE email = ?",
                    email
            );
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid email or password");
        }

        String passwordHash = (String) user.get("password_hash");
        if (!passwordEncoder.matches(rawPassword, passwordHash)) {
            throw new IllegalArgumentException("Invalid email or password");
        }

        String status = (String) user.get("status");
        if (!"ACTIVE".equalsIgnoreCase(status)) {
            throw new IllegalStateException("Account is not active");
        }

        UUID userId = (UUID) user.get("id");
        UUID orgId = (UUID) user.get("organization_id");
        String role = (String) user.get("role");

        superAdminJdbcTemplate.update("UPDATE users SET last_login_at = NOW() WHERE id = ?", userId);

        String token = jwtTokenService.generateTenantToken(userId, orgId, email, role);
        return new AuthResponse(token, userId, orgId, email, role);
    }

    /**
     * Authenticates a platform super admin.
     */
    @Transactional
    public AuthResponse loginSuperAdmin(String email, String rawPassword) {
        Map<String, Object> admin;
        try {
            admin = superAdminJdbcTemplate.queryForMap(
                    "SELECT id, password_hash, is_active FROM platform_admins WHERE email = ?",
                    email
            );
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid platform admin credentials");
        }

        String passwordHash = (String) admin.get("password_hash");
        if (!passwordEncoder.matches(rawPassword, passwordHash)) {
            throw new IllegalArgumentException("Invalid platform admin credentials");
        }

        Boolean isActive = (Boolean) admin.get("is_active");
        if (!Boolean.TRUE.equals(isActive)) {
            throw new IllegalStateException("Platform admin account disabled");
        }

        UUID adminId = (UUID) admin.get("id");
        superAdminJdbcTemplate.update("UPDATE platform_admins SET last_login_at = NOW() WHERE id = ?", adminId);

        String token = jwtTokenService.generateSuperAdminToken(adminId, email);
        return new AuthResponse(token, adminId, null, email, "SUPER_ADMIN");
    }
}

