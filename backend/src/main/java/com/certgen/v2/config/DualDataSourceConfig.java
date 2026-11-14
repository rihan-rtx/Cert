package com.certgen.v2.config;

import com.certgen.v2.security.TenantContextSigner;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.flyway.FlywayMigrationInitializer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.Map;

@Configuration
public class DualDataSourceConfig {

    @Value("${spring.datasource.url:jdbc:postgresql://localhost:5432/certgen}")
    private String jdbcUrl;

    @Value("${spring.datasource.admin-username:postgres}")
    private String adminUsername;

    @Value("${spring.datasource.admin-password:1234}")
    private String adminPassword;

    @Value("${spring.datasource.tenant-username:app_tenant_user}")
    private String tenantUsername;

    @Value("${spring.datasource.tenant-password:tenant_password}")
    private String tenantPassword;

    @Value("${spring.datasource.superadmin-username:app_superadmin_user}")
    private String superAdminUsername;

    @Value("${spring.datasource.superadmin-password:superadmin_password}")
    private String superAdminPassword;

    @Bean(name = "adminDataSource")
    public DataSource adminDataSource() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(jdbcUrl);
        config.setUsername(adminUsername);
        config.setPassword(adminPassword);
        config.setPoolName("Admin-HikariCP");
        config.setMaximumPoolSize(5);
        config.setMinimumIdle(2);
        return new HikariDataSource(config);
    }

    @Bean(name = "tenantDataSource")
    public DataSource tenantDataSource() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(jdbcUrl);
        config.setUsername(tenantUsername);
        config.setPassword(tenantPassword);
        config.setPoolName("Tenant-HikariCP");
        config.setMaximumPoolSize(20);
        config.setMinimumIdle(5);
        return new HikariDataSource(config);
    }

    @Bean(name = "superAdminDataSource")
    public DataSource superAdminDataSource() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(jdbcUrl);
        config.setUsername(superAdminUsername);
        config.setPassword(superAdminPassword);
        config.setPoolName("SuperAdmin-HikariCP");
        config.setMaximumPoolSize(5);
        config.setMinimumIdle(2);
        return new HikariDataSource(config);
    }

    @Bean
    @Primary
    public DataSource routingDataSource(
            @Qualifier("tenantDataSource") DataSource tenantDataSource,
            @Qualifier("superAdminDataSource") DataSource superAdminDataSource,
            TenantContextSigner signer) {

        TenantRoutingDataSource routingDataSource = new TenantRoutingDataSource();
        routingDataSource.setSigner(signer);

        Map<Object, Object> targetDataSources = new HashMap<>();
        targetDataSources.put(TenantRoutingDataSource.DataSourceType.TENANT, tenantDataSource);
        targetDataSources.put(TenantRoutingDataSource.DataSourceType.SUPERADMIN, superAdminDataSource);

        routingDataSource.setTargetDataSources(targetDataSources);
        routingDataSource.setDefaultTargetDataSource(tenantDataSource);
        routingDataSource.afterPropertiesSet();

        return routingDataSource;
    }

    @Bean
    public Flyway flyway(@Qualifier("adminDataSource") DataSource adminDataSource) {
        Flyway flyway = Flyway.configure()
                .dataSource(adminDataSource)
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                .load();
        flyway.migrate();
        return flyway;
    }

    @Bean
    public FlywayMigrationInitializer flywayMigrationInitializer(Flyway flyway) {
        return new FlywayMigrationInitializer(flyway, null);
    }

    @Bean
    @Primary
    public JdbcTemplate jdbcTemplate(DataSource routingDataSource) {
        return new JdbcTemplate(routingDataSource);
    }

    @Bean(name = "adminJdbcTemplate")
    public JdbcTemplate adminJdbcTemplate(@Qualifier("adminDataSource") DataSource adminDataSource) {
        return new JdbcTemplate(adminDataSource);
    }

    @Bean(name = "superAdminJdbcTemplate")
    public JdbcTemplate superAdminJdbcTemplate(@Qualifier("superAdminDataSource") DataSource superAdminDataSource) {
        return new JdbcTemplate(superAdminDataSource);
    }

    @Bean(name = "transactionManager")
    @Primary
    public PlatformTransactionManager transactionManager(DataSource routingDataSource) {
        return new DataSourceTransactionManager(routingDataSource);
    }

    @Bean(name = "superAdminTransactionManager")
    public PlatformTransactionManager superAdminTransactionManager(
            @Qualifier("superAdminDataSource") DataSource superAdminDataSource) {
        return new DataSourceTransactionManager(superAdminDataSource);
    }
}
