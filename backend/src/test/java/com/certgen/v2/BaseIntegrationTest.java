package com.certgen.v2;

import com.certgen.v2.security.TenantContextHolder;
import com.certgen.v2.security.TenantContextService;
import com.certgen.v2.security.TenantContextSigner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.UUID;

@SpringBootTest
@Testcontainers
@ActiveProfiles("test")
public abstract class BaseIntegrationTest {

    // Singleton PostgreSQL Testcontainer for optimal test speed and isolated transactions
    protected static final PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>("postgres:16-alpine")
            .withDatabaseName("certgen_test")
            .withUsername("postgres")
            .withPassword("testpass");

    static {
        postgres.start();
    }

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.admin-username", postgres::getUsername);
        registry.add("spring.datasource.admin-password", postgres::getPassword);
        registry.add("spring.datasource.tenant-username", () -> "app_tenant_user");
        registry.add("spring.datasource.tenant-password", () -> "tenant_password");
        registry.add("spring.datasource.superadmin-username", () -> "app_superadmin_user");
        registry.add("spring.datasource.superadmin-password", () -> "superadmin_password");
        registry.add("app.tenant-hmac-secret", () -> "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
    }

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    @Qualifier("adminJdbcTemplate")
    protected JdbcTemplate adminJdbcTemplate;

    @Autowired
    protected TenantContextSigner tenantContextSigner;

    @Autowired
    protected TenantContextService tenantContextService;

    @AfterEach
    void tearDownContext() {
        TenantContextHolder.clear();
    }

    protected UUID createTestOrganization(String name, String slug) {
        UUID orgId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO organizations (id, name, slug, status, settings_json) VALUES (?, ?, ?, 'ACTIVE', '{}'::jsonb)",
                orgId, name, slug
        );
        initializeWallet(orgId, new BigDecimal("1000.00"), BigDecimal.ZERO);
        return orgId;
    }

    protected void initializeWallet(UUID organizationId, BigDecimal available, BigDecimal reserved) {
        adminJdbcTemplate.update(
                "INSERT INTO wallets (id, organization_id, available_balance, reserved_balance) VALUES (?, ?, ?, ?) " +
                        "ON CONFLICT (organization_id) DO UPDATE SET available_balance = EXCLUDED.available_balance, reserved_balance = EXCLUDED.reserved_balance",
                UUID.randomUUID(), organizationId, available, reserved
        );
    }

    protected UUID createTestTemplateVersion(UUID organizationId) {
        UUID templateId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO templates (id, organization_id, name) VALUES (?, ?, 'Test Certificate Template')",
                templateId, organizationId
        );

        UUID versionId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO template_versions (id, organization_id, template_id, version_number, background_file_url, background_type, layout_json) " +
                        "VALUES (?, ?, ?, 1, 'https://r2.certgen.com/templates/test.pdf', 'PDF', '{\"elements\":[]}'::jsonb)",
                versionId, organizationId, templateId
        );

        adminJdbcTemplate.update(
                "UPDATE templates SET current_version_id = ? WHERE id = ?",
                versionId, templateId
        );

        return versionId;
    }
}

