package com.certgen.v2.service;

import com.certgen.v2.dto.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Service
public class SuperAdminOrganizationService {

    private static final Logger log = LoggerFactory.getLogger(SuperAdminOrganizationService.class);

    private final JdbcTemplate superAdminJdbcTemplate;
    private final PasswordEncoder passwordEncoder;
    private final ObjectMapper objectMapper;
    private final AuditLogService auditLogService;

    public SuperAdminOrganizationService(
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate superAdminJdbcTemplate,
            PasswordEncoder passwordEncoder,
            ObjectMapper objectMapper,
            AuditLogService auditLogService) {
        this.superAdminJdbcTemplate = superAdminJdbcTemplate;
        this.passwordEncoder = passwordEncoder;
        this.objectMapper = objectMapper;
        this.auditLogService = auditLogService;
    }

    @Transactional
    public OrganizationResponseDto createOrganization(
            OrganizationCreateRequestDto req,
            UUID superAdminId,
            String ipAddress) throws Exception {

        String normalizedSlug = req.slug().trim().toLowerCase();

        // 1. Check slug uniqueness
        Integer slugCount = superAdminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM organizations WHERE slug = ?",
                Integer.class,
                normalizedSlug
        );
        if (slugCount != null && slugCount > 0) {
            throw new IllegalArgumentException("Organization with slug '" + normalizedSlug + "' already exists");
        }

        // 2. Check admin email uniqueness
        String normalizedEmail = req.adminEmail().trim().toLowerCase();
        Integer emailCount = superAdminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE LOWER(email) = ?",
                Integer.class,
                normalizedEmail
        );
        if (emailCount != null && emailCount > 0) {
            throw new IllegalArgumentException("User email '" + normalizedEmail + "' is already registered");
        }

        UUID orgId = UUID.randomUUID();
        UUID walletId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        // 3. Prepare settings JSON
        Map<String, Object> settings = req.settings() != null ? new HashMap<>(req.settings()) : new HashMap<>();
        settings.putIfAbsent("duplicate_policy", "STRICT");
        settings.putIfAbsent("allowed_domains", List.of());
        String settingsJson = objectMapper.writeValueAsString(settings);

        // 4. Insert Organization
        superAdminJdbcTemplate.update(
                "INSERT INTO organizations (id, name, slug, status, settings_json, created_at) " +
                        "VALUES (?, ?, ?, 'ACTIVE', ?::jsonb, NOW())",
                orgId, req.name().trim(), normalizedSlug, settingsJson
        );

        // 5. Initialize Wallet
        BigDecimal initialBalance = req.initialCredits() != null ? req.initialCredits() : BigDecimal.ZERO;
        superAdminJdbcTemplate.update(
                "INSERT INTO wallets (id, organization_id, available_balance, reserved_balance, updated_at) " +
                        "VALUES (?, ?, ?, 0.00, NOW())",
                walletId, orgId, initialBalance
        );

        if (initialBalance.compareTo(BigDecimal.ZERO) > 0) {
            String idempotencyKey = "INITIAL_GRANT:" + orgId;
            String refId = (superAdminId != null) ? superAdminId.toString() : orgId.toString();
            superAdminJdbcTemplate.update(
                    "INSERT INTO wallet_transactions " +
                            "(id, organization_id, wallet_id, idempotency_key, amount, type, reference_type, reference_id, balance_after, created_at) " +
                            "VALUES (?, ?, ?, ?, ?, 'TOP_UP', 'MANUAL_ADJUSTMENT', ?, ?, NOW()) " +
                            "ON CONFLICT (idempotency_key) DO NOTHING",
                    UUID.randomUUID(), orgId, walletId, idempotencyKey, initialBalance, refId, initialBalance
            );
        }

        // 6. Create initial ORG_ADMIN user
        String rawPassword = req.adminPassword();
        if (rawPassword == null || rawPassword.isBlank()) {
            rawPassword = generateRandomPassword();
        }
        String passwordHash = passwordEncoder.encode(rawPassword);

        superAdminJdbcTemplate.update(
                "INSERT INTO users (id, organization_id, email, password_hash, role, status, created_at) " +
                        "VALUES (?, ?, ?, ?, 'ORG_ADMIN', 'ACTIVE', NOW())",
                userId, orgId, normalizedEmail, passwordHash
        );

        // 7. Record Audit Log
        auditLogService.recordEvent(
                orgId,
                superAdminId,
                "PLATFORM_ADMIN",
                "ORGANIZATION_CREATED",
                "ORGANIZATION",
                orgId.toString(),
                Map.of("name", req.name(), "slug", normalizedSlug, "adminEmail", normalizedEmail, "initialCredits", initialBalance),
                ipAddress
        );

        log.info("Super-Admin created organization '{}' (id: {}, slug: {}) with initial credits {}",
                req.name(), orgId, normalizedSlug, initialBalance);

        return getOrganizationDetails(orgId);
    }

    public OrganizationPageResponseDto listOrganizations(int page, int size, String status, String search) {
        int validPage = Math.max(0, page);
        int validSize = Math.min(100, Math.max(1, size));
        int offset = validPage * validSize;

        StringBuilder whereClause = new StringBuilder(" WHERE 1=1 ");
        List<Object> params = new ArrayList<>();

        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            whereClause.append(" AND o.status = ? ");
            params.add(status.trim().toUpperCase());
        }

        if (search != null && !search.isBlank()) {
            whereClause.append(" AND (LOWER(o.name) LIKE ? OR LOWER(o.slug) LIKE ?) ");
            String term = "%" + search.trim().toLowerCase() + "%";
            params.add(term);
            params.add(term);
        }

        String countSql = "SELECT COUNT(*) FROM organizations o " + whereClause;
        Long totalCount = superAdminJdbcTemplate.queryForObject(countSql, Long.class, params.toArray());
        long totalItems = totalCount != null ? totalCount : 0L;
        int totalPages = (int) Math.ceil((double) totalItems / validSize);

        String selectSql = "SELECT o.id, o.name, o.slug, o.status, o.created_at, " +
                "COALESCE(w.available_balance, 0.00) as available_balance, " +
                "(SELECT COUNT(*) FROM users u WHERE u.organization_id = o.id) as user_count, " +
                "(SELECT COUNT(*) FROM certificates c WHERE c.organization_id = o.id) as cert_count " +
                "FROM organizations o " +
                "LEFT JOIN wallets w ON o.id = w.organization_id " +
                whereClause +
                " ORDER BY o.created_at DESC LIMIT ? OFFSET ?";

        List<Object> queryParams = new ArrayList<>(params);
        queryParams.add(validSize);
        queryParams.add(offset);

        List<OrganizationSummaryDto> items = superAdminJdbcTemplate.query(selectSql, (rs, rowNum) -> {
            UUID id = (UUID) rs.getObject("id");
            String name = rs.getString("name");
            String slug = rs.getString("slug");
            String orgStatus = rs.getString("status");
            Timestamp createdAtTs = rs.getTimestamp("created_at");
            Instant createdAt = createdAtTs != null ? createdAtTs.toInstant() : Instant.now();
            BigDecimal balance = rs.getBigDecimal("available_balance");
            long userCount = rs.getLong("user_count");
            long certCount = rs.getLong("cert_count");

            return new OrganizationSummaryDto(id, name, slug, orgStatus, createdAt, userCount, certCount, balance);
        }, queryParams.toArray());

        return new OrganizationPageResponseDto(items, validPage, validSize, totalItems, totalPages);
    }

    public OrganizationResponseDto getOrganizationDetails(UUID organizationId) {
        String orgSql = "SELECT id, name, slug, status, settings_json, created_at FROM organizations WHERE id = ?";
        List<Map<String, Object>> rows = superAdminJdbcTemplate.queryForList(orgSql, organizationId);
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Organization not found with ID: " + organizationId);
        }

        Map<String, Object> orgRow = rows.get(0);
        String name = (String) orgRow.get("name");
        String slug = (String) orgRow.get("slug");
        String status = (String) orgRow.get("status");
        Timestamp createdAtTs = (Timestamp) orgRow.get("created_at");
        Instant createdAt = createdAtTs != null ? createdAtTs.toInstant() : Instant.now();

        Map<String, Object> settings = Map.of();
        String settingsStr = String.valueOf(orgRow.get("settings_json"));
        if (settingsStr != null && !settingsStr.isBlank()) {
            try {
                settings = objectMapper.readValue(settingsStr, Map.class);
            } catch (Exception ignored) {}
        }

        // Wallet balances
        BigDecimal availableBalance = BigDecimal.ZERO;
        BigDecimal reservedBalance = BigDecimal.ZERO;
        String walletSql = "SELECT available_balance, reserved_balance FROM wallets WHERE organization_id = ?";
        List<Map<String, Object>> walletRows = superAdminJdbcTemplate.queryForList(walletSql, organizationId);
        if (!walletRows.isEmpty()) {
            availableBalance = (BigDecimal) walletRows.get(0).get("available_balance");
            reservedBalance = (BigDecimal) walletRows.get(0).get("reserved_balance");
        }

        // Entity counts
        long userCount = queryCount("SELECT COUNT(*) FROM users WHERE organization_id = ?", organizationId);
        long certCount = queryCount("SELECT COUNT(*) FROM certificates WHERE organization_id = ?", organizationId);
        long templateCount = queryCount("SELECT COUNT(*) FROM templates WHERE organization_id = ?", organizationId);
        long batchCount = queryCount("SELECT COUNT(*) FROM batch_jobs WHERE organization_id = ?", organizationId);

        return new OrganizationResponseDto(
                organizationId,
                name,
                slug,
                status,
                settings,
                createdAt,
                availableBalance,
                reservedBalance,
                userCount,
                certCount,
                templateCount,
                batchCount
        );
    }

    @Transactional
    public OrganizationResponseDto updateOrganization(
            UUID organizationId,
            OrganizationUpdateRequestDto req,
            UUID superAdminId,
            String ipAddress) throws Exception {

        OrganizationResponseDto existing = getOrganizationDetails(organizationId);

        String newName = (req.name() != null && !req.name().isBlank()) ? req.name().trim() : existing.name();
        Map<String, Object> newSettings = new HashMap<>(existing.settings());
        if (req.settings() != null) {
            newSettings.putAll(req.settings());
        }
        String settingsJson = objectMapper.writeValueAsString(newSettings);

        superAdminJdbcTemplate.update(
                "UPDATE organizations SET name = ?, settings_json = ?::jsonb WHERE id = ?",
                newName, settingsJson, organizationId
        );

        auditLogService.recordEvent(
                organizationId,
                superAdminId,
                "PLATFORM_ADMIN",
                "ORGANIZATION_UPDATED",
                "ORGANIZATION",
                organizationId.toString(),
                Map.of("previous_name", existing.name(), "new_name", newName, "settings", newSettings),
                ipAddress
        );

        log.info("Super-Admin updated organization {} (name: {})", organizationId, newName);
        return getOrganizationDetails(organizationId);
    }

    @Transactional
    public OrganizationResponseDto updateOrganizationStatus(
            UUID organizationId,
            OrganizationStatusUpdateRequestDto req,
            UUID superAdminId,
            String ipAddress) {

        String requestedStatus = req.status().trim().toUpperCase();
        if (!List.of("ACTIVE", "SUSPENDED", "ARCHIVED").contains(requestedStatus)) {
            throw new IllegalArgumentException("Invalid organization status: '" + req.status() +
                    "'. Allowed values: ACTIVE, SUSPENDED, ARCHIVED");
        }

        if (req.reason() == null || req.reason().trim().isBlank()) {
            throw new IllegalArgumentException("Reason for status change is required");
        }

        OrganizationResponseDto existing = getOrganizationDetails(organizationId);
        String oldStatus = existing.status();

        superAdminJdbcTemplate.update(
                "UPDATE organizations SET status = ? WHERE id = ?",
                requestedStatus, organizationId
        );

        auditLogService.recordEvent(
                organizationId,
                superAdminId,
                "PLATFORM_ADMIN",
                "ORGANIZATION_STATUS_CHANGED",
                "ORGANIZATION",
                organizationId.toString(),
                Map.of(
                        "old_status", oldStatus,
                        "new_status", requestedStatus,
                        "reason", req.reason() != null ? req.reason() : "Operator action"
                ),
                ipAddress
        );

        log.info("Super-Admin transitioned organization {} status from {} to {}",
                organizationId, oldStatus, requestedStatus);

        return getOrganizationDetails(organizationId);
    }

    public List<OrganizationUserDto> listOrganizationUsers(UUID organizationId) {
        // Verify org exists
        getOrganizationDetails(organizationId);

        String sql = "SELECT id, organization_id, email, role, status, last_login_at, created_at " +
                "FROM users WHERE organization_id = ? ORDER BY created_at ASC";

        return superAdminJdbcTemplate.query(sql, (rs, rowNum) -> {
            UUID id = (UUID) rs.getObject("id");
            UUID orgId = (UUID) rs.getObject("organization_id");
            String email = rs.getString("email");
            String role = rs.getString("role");
            String status = rs.getString("status");
            Timestamp lastLoginTs = rs.getTimestamp("last_login_at");
            Instant lastLoginAt = lastLoginTs != null ? lastLoginTs.toInstant() : null;
            Timestamp createdTs = rs.getTimestamp("created_at");
            Instant createdAt = createdTs != null ? createdTs.toInstant() : Instant.now();

            return new OrganizationUserDto(id, orgId, email, role, status, lastLoginAt, createdAt);
        }, organizationId);
    }

    public PlatformOverviewDto getPlatformOverview() {
        long totalOrgs = queryCount("SELECT COUNT(*) FROM organizations");
        long activeOrgs = queryCount("SELECT COUNT(*) FROM organizations WHERE status = 'ACTIVE'");
        long suspendedOrgs = queryCount("SELECT COUNT(*) FROM organizations WHERE status = 'SUSPENDED'");
        long archivedOrgs = queryCount("SELECT COUNT(*) FROM organizations WHERE status = 'ARCHIVED'");
        long totalUsers = queryCount("SELECT COUNT(*) FROM users");
        long totalCerts = queryCount("SELECT COUNT(*) FROM certificates");
        long totalBatches = queryCount("SELECT COUNT(*) FROM batch_jobs");

        BigDecimal totalCredits = superAdminJdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(available_balance), 0.00) FROM wallets",
                BigDecimal.class
        );
        if (totalCredits == null) totalCredits = BigDecimal.ZERO;

        BigDecimal totalRevenue = superAdminJdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(amount_inr), 0.00) FROM payment_orders WHERE status = 'SUCCESS' OR status = 'CAPTURED'",
                BigDecimal.class
        );
        if (totalRevenue == null) totalRevenue = BigDecimal.ZERO;

        return new PlatformOverviewDto(
                totalOrgs,
                activeOrgs,
                suspendedOrgs,
                archivedOrgs,
                totalUsers,
                totalCerts,
                totalBatches,
                totalCredits,
                totalRevenue
        );
    }

    private long queryCount(String sql, Object... params) {
        Long count = superAdminJdbcTemplate.queryForObject(sql, Long.class, params);
        return count != null ? count : 0L;
    }

    private String generateRandomPassword() {
        String chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!@#$%^&*";
        SecureRandom sr = new SecureRandom();
        StringBuilder sb = new StringBuilder(24);
        for (int i = 0; i < 24; i++) {
            sb.append(chars.charAt(sr.nextInt(chars.length())));
        }
        return sb.toString();
    }
}
