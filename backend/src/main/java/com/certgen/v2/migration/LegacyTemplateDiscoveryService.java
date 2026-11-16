package com.certgen.v2.migration;

import com.certgen.v2.service.storage.StorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.codec.digest.DigestUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.*;

@Service
public class LegacyTemplateDiscoveryService {

    private static final Logger log = LoggerFactory.getLogger(LegacyTemplateDiscoveryService.class);

    private final JdbcTemplate superAdminJdbcTemplate;
    private final StorageService storageService;
    private final MigrationConflictLogger conflictLogger;
    private final MigrationProperties properties;
    private final ObjectMapper objectMapper;

    public record DiscoveredTemplateMapping(
            Map<Integer, UUID> legacyIdToVersionMap,
            UUID defaultTemplateVersionId,
            UUID nullFallbackTemplateVersionId,
            Map<Integer, String> templateStatusMap
    ) {}

    public LegacyTemplateDiscoveryService(
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate superAdminJdbcTemplate,
            @Autowired(required = false) StorageService storageService,
            MigrationConflictLogger conflictLogger,
            MigrationProperties properties,
            ObjectMapper objectMapper) {
        this.superAdminJdbcTemplate = superAdminJdbcTemplate;
        this.storageService = storageService;
        this.conflictLogger = conflictLogger;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    /**
     * Executes Stage 1 template discovery and registration:
     * 1. Bootstraps the system 'Legacy Null Fallback Template' (CERTIFICATE OF COMPLETION / This is to certify that).
     * 2. Queries legacy MySQL templates in ascending ID order.
     * 3. Dynamically identifies Default Template, Jav(a)lution, and all custom templates.
     * 4. Inspects and copies assets with SHA-256 verification (halting on missing assets unless overridden).
     * 5. Computes canonical fingerprints to guarantee safe idempotency and detect configuration conflicts on restart.
     */
    public DiscoveredTemplateMapping discoverAndRegisterTemplates(
            Connection legacyConn,
            UUID organizationId) throws Exception {

        Map<Integer, UUID> legacyIdToVersionMap = new HashMap<>();
        Map<Integer, String> templateStatusMap = new HashMap<>();

        // 1. Register or retrieve the system Legacy Null Fallback Template
        UUID nullFallbackVersionId = ensureNullFallbackTemplate(organizationId);

        UUID discoveredDefaultVersionId = null;

        // 2. Query legacy MySQL templates table in ascending ID order
        String query = "SELECT id, name, logo_path, background_image, content_text FROM templates ORDER BY id ASC";
        try (Statement stmt = legacyConn.createStatement();
             ResultSet rs = stmt.executeQuery(query)) {

            while (rs.next()) {
                int legacyId = rs.getInt("id");
                String name = rs.getString("name");
                String logoPath = rs.getString("logo_path");
                String bgPath = rs.getString("background_image");
                String contentText = rs.getString("content_text");

                if (name == null || name.isBlank()) {
                    name = "Legacy Template " + legacyId;
                }

                boolean isJavalution = name.toLowerCase().contains("jav(a)lution");
                boolean isDefaultName = name.trim().equalsIgnoreCase("Default Template");

                // Asset inspection and copying
                AssetResult logoAsset = processAsset(logoPath, "logo", legacyId, name);
                AssetResult bgAsset = processAsset(bgPath, "background", legacyId, name);

                // Handle missing assets for custom or specialized templates
                String status = "ASSETS_VERIFIED";
                if (logoAsset.missing() || bgAsset.missing()) {
                    if (!properties.isAllowMissingAssets()) {
                        String missingDetail = (logoAsset.missing() ? "logo: " + logoAsset.resolvedPath() : "") +
                                (bgAsset.missing() ? " background: " + bgAsset.resolvedPath() : "");
                        throw new IllegalStateException("CRITICAL: Missing legacy template assets for template '" +
                                name + "' (id=" + legacyId + "): [" + missingDetail + "]. " +
                                "Provide correct --legacy-assets-dir or explicitly permit degraded migration via --allow-missing-assets=true.");
                    }
                    status = "DEGRADED_ASSET_MISSING";
                    log.warn("Template '{}' (id={}) registered as DEGRADED_ASSET_MISSING due to missing assets: logo={}, bg={}",
                            name, legacyId, logoAsset.resolvedPath(), bgAsset.resolvedPath());
                }

                // Canonical source fingerprint computation
                String canonicalFingerprint = computeFingerprint(name, contentText, logoAsset.sha256(), bgAsset.sha256(), isJavalution);

                // Check for existing template under this organization in v2
                UUID versionId = registerOrVerifyTemplate(
                        organizationId,
                        legacyId,
                        name,
                        contentText,
                        isJavalution,
                        isDefaultName,
                        logoAsset,
                        bgAsset,
                        canonicalFingerprint,
                        status
                );

                legacyIdToVersionMap.put(legacyId, versionId);
                templateStatusMap.put(legacyId, status);

                if (isDefaultName || (discoveredDefaultVersionId == null && legacyId == 1)) {
                    discoveredDefaultVersionId = versionId;
                }
            }
        }

        // If no template was named 'Default Template' in source, fall back to null-fallback or earliest registered
        if (discoveredDefaultVersionId == null) {
            discoveredDefaultVersionId = legacyIdToVersionMap.getOrDefault(1, nullFallbackVersionId);
        }

        log.info("Completed Stage 1 Template Discovery: Discovered {} legacy templates. Default Version: {}, Null Fallback Version: {}",
                legacyIdToVersionMap.size(), discoveredDefaultVersionId, nullFallbackVersionId);

        return new DiscoveredTemplateMapping(
                Collections.unmodifiableMap(legacyIdToVersionMap),
                discoveredDefaultVersionId,
                nullFallbackVersionId,
                Collections.unmodifiableMap(templateStatusMap)
        );
    }

    private UUID ensureNullFallbackTemplate(UUID organizationId) throws Exception {
        String templateName = "Legacy Null Fallback Template";
        List<Map<String, Object>> existing = superAdminJdbcTemplate.queryForList(
                "SELECT id, current_version_id FROM templates WHERE organization_id = ? AND name = ?",
                organizationId, templateName
        );

        if (!existing.isEmpty()) {
            UUID verId = (UUID) existing.get(0).get("current_version_id");
            if (verId != null) {
                return verId;
            }
        }

        UUID templateId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();

        Map<String, Object> layoutMap = new HashMap<>();
        layoutMap.put("title", "CERTIFICATE OF COMPLETION");
        layoutMap.put("subtitle", "This is to certify that");
        layoutMap.put("type", "LEGACY_NULL_FALLBACK");
        layoutMap.put("elements", List.of(
                Map.of("key", "title", "text", "CERTIFICATE OF COMPLETION", "font_size", 36),
                Map.of("key", "subtitle", "text", "This is to certify that", "font_size", 20),
                Map.of("key", "recipient_name", "type", "text", "font_size", 42),
                Map.of("key", "course_name", "type", "text", "font_size", 18),
                Map.of("key", "qr_code", "type", "qr_code", "x", 692, "y", 50, "width", 100, "height", 100)
        ));
        String layoutJson = objectMapper.writeValueAsString(layoutMap);

        superAdminJdbcTemplate.update(
                "INSERT INTO templates (id, organization_id, name, is_archived, created_at) VALUES (?, ?, ?, FALSE, NOW()) " +
                        "ON CONFLICT DO NOTHING",
                templateId, organizationId, templateName
        );

        superAdminJdbcTemplate.update(
                "INSERT INTO template_versions (id, organization_id, template_id, version_number, background_file_url, background_type, page_width, page_height, orientation, layout_json, created_at) " +
                        "VALUES (?, ?, ?, 1, 'builtin://canvas/white', 'CANVAS', 842, 595, 'LANDSCAPE', ?::jsonb, NOW()) " +
                        "ON CONFLICT (template_id, version_number) DO NOTHING",
                versionId, organizationId, templateId, layoutJson
        );

        superAdminJdbcTemplate.update(
                "UPDATE templates SET current_version_id = ? WHERE id = ? AND current_version_id IS NULL",
                versionId, templateId
        );

        return versionId;
    }

    private UUID registerOrVerifyTemplate(
            UUID organizationId,
            int legacyId,
            String name,
            String contentText,
            boolean isJavalution,
            boolean isDefaultName,
            AssetResult logoAsset,
            AssetResult bgAsset,
            String canonicalFingerprint,
            String assetStatus) throws Exception {

        List<Map<String, Object>> existing = superAdminJdbcTemplate.queryForList(
                "SELECT t.id as template_id, tv.id as version_id, tv.layout_json " +
                        "FROM templates t JOIN template_versions tv ON t.id = tv.template_id " +
                        "WHERE t.organization_id = ? AND t.name = ? AND tv.version_number = 1",
                organizationId, name
        );

        if (!existing.isEmpty()) {
            Map<String, Object> row = existing.get(0);
            UUID existingVersionId = (UUID) row.get("version_id");
            String layoutJsonStr = String.valueOf(row.get("layout_json"));
            Map<?, ?> existingLayout = objectMapper.readValue(layoutJsonStr, Map.class);
            String existingFingerprint = String.valueOf(existingLayout.get("source_fingerprint"));

            if (canonicalFingerprint.equals(existingFingerprint)) {
                log.info("Safely reused existing v2 template '{}' (version {}) with matching fingerprint",
                        name, existingVersionId);
                return existingVersionId;
            } else {
                String failureReason = "Template configuration conflict for '" + name + "': existing fingerprint [" +
                        existingFingerprint + "] does not match source fingerprint [" + canonicalFingerprint + "]";
                conflictLogger.logConflict(
                        "TEMPLATE-" + legacyId,
                        legacyId,
                        List.of("layout_json.source_fingerprint"),
                        Map.of("legacy_name", name, "source_fingerprint", canonicalFingerprint),
                        Map.of("target_fingerprint", existingFingerprint),
                        failureReason
                );
                throw new IllegalStateException("CRITICAL CONFLICT: " + failureReason);
            }
        }

        UUID templateId = UUID.randomUUID();
        UUID versionId = UUID.randomUUID();

        Map<String, Object> layoutMap = new HashMap<>();
        layoutMap.put("legacy_id", legacyId);
        layoutMap.put("source_fingerprint", canonicalFingerprint);
        layoutMap.put("asset_status", assetStatus);
        layoutMap.put("content_text", contentText);

        String bgUrl = bgAsset.url() != null ? bgAsset.url() : "builtin://canvas/white";
        String bgType = bgUrl.endsWith(".pdf") ? "PDF" : (bgUrl.endsWith(".jpg") ? "JPG" : "PNG");

        if (isJavalution) {
            layoutMap.put("title", "Jav(a)lution Certificate");
            layoutMap.put("type", "JAVALUTION");
            layoutMap.put("elements", List.of(
                    Map.of("key", "recipient_name", "type", "text", "font", "Times-BoldItalic", "font_size", 32, "x", 420, "y", 230),
                    Map.of("key", "qr_code", "type", "qr_code", "x", 710, "y", 200, "width", 90, "height", 90),
                    Map.of("key", "watermark", "type", "watermark", "font", "Helvetica-Oblique", "font_size", 11, "x", 420, "y", 30)
            ));
        } else {
            String title = (isDefaultName) ? "DEFAULT TEMPLATE" : name.toUpperCase();
            String subtitle = (contentText != null && !contentText.isBlank()) ? contentText : "This is proudly presented to";
            layoutMap.put("title", title);
            layoutMap.put("subtitle", subtitle);
            layoutMap.put("type", isDefaultName ? "DEFAULT_TEMPLATE" : "CUSTOM");
            layoutMap.put("elements", List.of(
                    Map.of("key", "title", "text", title, "font_size", 36),
                    Map.of("key", "subtitle", "text", subtitle, "font_size", 20),
                    Map.of("key", "recipient_name", "type", "text", "font_size", 42),
                    Map.of("key", "course_name", "type", "text", "font_size", 18),
                    Map.of("key", "qr_code", "type", "qr_code", "x", 692, "y", 50, "width", 100, "height", 100)
            ));
            if (logoAsset.url() != null) {
                layoutMap.put("logo_url", logoAsset.url());
            }
        }

        String layoutJson = objectMapper.writeValueAsString(layoutMap);

        superAdminJdbcTemplate.update(
                "INSERT INTO templates (id, organization_id, name, is_archived, created_at) VALUES (?, ?, ?, FALSE, NOW())",
                templateId, organizationId, name
        );

        superAdminJdbcTemplate.update(
                "INSERT INTO template_versions (id, organization_id, template_id, version_number, background_file_url, background_type, page_width, page_height, orientation, layout_json, created_at) " +
                        "VALUES (?, ?, ?, 1, ?, ?, 842, 595, 'LANDSCAPE', ?::jsonb, NOW())",
                versionId, organizationId, templateId, bgUrl, bgType, layoutJson
        );

        superAdminJdbcTemplate.update(
                "UPDATE templates SET current_version_id = ? WHERE id = ?",
                versionId, templateId
        );

        log.info("Registered new v2 template '{}' (id={}, versionId={}) with fingerprint {}",
                name, templateId, versionId, canonicalFingerprint);

        return versionId;
    }

    private record AssetResult(String url, String sha256, boolean missing, String resolvedPath) {}

    private AssetResult processAsset(String originalPath, String type, int legacyId, String templateName) {
        if (originalPath == null || originalPath.isBlank()) {
            return new AssetResult(null, "NONE", false, null);
        }

        Path assetPath = resolveAssetPath(originalPath);
        if (assetPath == null || !Files.isReadable(assetPath)) {
            return new AssetResult(null, "MISSING", true, String.valueOf(assetPath != null ? assetPath : originalPath));
        }

        try {
            byte[] bytes = Files.readAllBytes(assetPath);
            String sha256 = DigestUtils.sha256Hex(bytes);

            String storedUrl = null;
            if (storageService != null) {
                storedUrl = storageService.storeTemplateAsset(assetPath.getFileName().toString(), bytes, Files.probeContentType(assetPath));
            } else {
                storedUrl = "/uploads/templates/" + assetPath.getFileName().toString();
            }

            return new AssetResult(storedUrl, sha256, false, assetPath.toString());
        } catch (Exception ex) {
            log.error("Failed to copy/verify template asset {}: {}", assetPath, ex.getMessage());
            return new AssetResult(null, "ERROR", true, assetPath.toString());
        }
    }

    private Path resolveAssetPath(String rawPath) {
        if (rawPath == null || rawPath.isBlank()) return null;

        // 1. Direct path check
        Path p = Paths.get(rawPath);
        if (Files.isReadable(p)) return p.toAbsolutePath().normalize();

        // 2. Relative to configured legacy-assets-dir
        if (properties.getLegacyAssetsDir() != null && !properties.getLegacyAssetsDir().isBlank()) {
            Path fromConfig = Paths.get(properties.getLegacyAssetsDir()).resolve(p.getFileName()).normalize();
            if (Files.isReadable(fromConfig)) return fromConfig.toAbsolutePath();
        }

        // 3. Known project locations (e.g. webapp/assets/templates)
        Path projectWebapp = Paths.get("src/main/webapp/assets/templates").resolve(p.getFileName()).normalize();
        if (Files.isReadable(projectWebapp)) return projectWebapp.toAbsolutePath();

        Path rootPath = Paths.get(p.getFileName().toString()).normalize();
        if (Files.isReadable(rootPath)) return rootPath.toAbsolutePath();

        return p.toAbsolutePath().normalize();
    }

    private String computeFingerprint(String name, String contentText, String logoSha256, String bgSha256, boolean isJavalution) {
        String canonical = "name=" + (name != null ? name.trim() : "") +
                "|content=" + (contentText != null ? contentText.trim() : "") +
                "|logo=" + (logoSha256 != null ? logoSha256 : "NONE") +
                "|bg=" + (bgSha256 != null ? bgSha256 : "NONE") +
                "|javalution=" + isJavalution;
        return DigestUtils.sha256Hex(canonical);
    }
}
