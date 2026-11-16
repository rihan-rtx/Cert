package com.certgen.v2.migration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "migration")
public class MigrationProperties {

    /**
     * Filesystem directory containing legacy uploaded template assets (logos, background images).
     */
    private String legacyAssetsDir = "";

    /**
     * Operator-specified verified email address for the migrated legacy administrator.
     */
    private String legacyAdminEmail;

    /**
     * Whether to permit migration continuation with degraded templates if referenced assets are missing.
     * Default is false (strict fail-fast).
     */
    private boolean allowMissingAssets = false;

    /**
     * Keyset streaming batch size for certificate chunks.
     * Default is 500.
     */
    private int chunkSize = 500;

    /**
     * Target organization name for migrated legacy assets and certificates.
     */
    private String legacyOrgName = "Legacy Organization";

    /**
     * Target organization slug for migrated legacy assets and certificates.
     */
    private String legacyOrgSlug = "legacy-org";

    /**
     * Legacy MySQL JDBC connection URL.
     */
    private String sourceJdbcUrl;

    /**
     * Legacy MySQL JDBC username.
     */
    private String sourceUsername;

    /**
     * Legacy MySQL JDBC password.
     */
    private String sourcePassword;

    /**
     * Legacy MySQL JDBC driver class name.
     */
    private String sourceDriverClassName = "com.mysql.cj.jdbc.Driver";

    public String getLegacyAssetsDir() {
        return legacyAssetsDir;
    }

    public void setLegacyAssetsDir(String legacyAssetsDir) {
        this.legacyAssetsDir = legacyAssetsDir;
    }

    public String getLegacyAdminEmail() {
        return legacyAdminEmail;
    }

    public void setLegacyAdminEmail(String legacyAdminEmail) {
        this.legacyAdminEmail = legacyAdminEmail;
    }

    public boolean isAllowMissingAssets() {
        return allowMissingAssets;
    }

    public void setAllowMissingAssets(boolean allowMissingAssets) {
        this.allowMissingAssets = allowMissingAssets;
    }

    public int getChunkSize() {
        return chunkSize;
    }

    public void setChunkSize(int chunkSize) {
        this.chunkSize = chunkSize;
    }

    public String getLegacyOrgName() {
        return legacyOrgName;
    }

    public void setLegacyOrgName(String legacyOrgName) {
        this.legacyOrgName = legacyOrgName;
    }

    public String getLegacyOrgSlug() {
        return legacyOrgSlug;
    }

    public void setLegacyOrgSlug(String legacyOrgSlug) {
        this.legacyOrgSlug = legacyOrgSlug;
    }

    public String getSourceJdbcUrl() {
        return sourceJdbcUrl;
    }

    public void setSourceJdbcUrl(String sourceJdbcUrl) {
        this.sourceJdbcUrl = sourceJdbcUrl;
    }

    public String getSourceUsername() {
        return sourceUsername;
    }

    public void setSourceUsername(String sourceUsername) {
        this.sourceUsername = sourceUsername;
    }

    public String getSourcePassword() {
        return sourcePassword;
    }

    public void setSourcePassword(String sourcePassword) {
        this.sourcePassword = sourcePassword;
    }

    public String getSourceDriverClassName() {
        return sourceDriverClassName;
    }

    public void setSourceDriverClassName(String sourceDriverClassName) {
        this.sourceDriverClassName = sourceDriverClassName;
    }
}
