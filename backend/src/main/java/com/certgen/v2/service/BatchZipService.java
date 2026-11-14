package com.certgen.v2.service;

import com.certgen.v2.security.TenantContextService;
import com.certgen.v2.service.storage.StorageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Service
public class BatchZipService {

    private static final Logger log = LoggerFactory.getLogger(BatchZipService.class);

    private final JdbcTemplate jdbcTemplate;
    private final JdbcTemplate adminJdbcTemplate;
    private final CertificateIssuanceService certificateService;
    private final TenantContextService tenantContextService;
    private final StorageService storageService;
    private final Path scratchPath;

    public BatchZipService(
            JdbcTemplate jdbcTemplate,
            @Qualifier("superAdminJdbcTemplate") JdbcTemplate adminJdbcTemplate,
            CertificateIssuanceService certificateService,
            TenantContextService tenantContextService,
            StorageService storageService,
            @Value("${app.storage.scratch-dir:uploads/scratch/zips}") String scratchDir) {
        this.jdbcTemplate = jdbcTemplate;
        this.adminJdbcTemplate = adminJdbcTemplate;
        this.certificateService = certificateService;
        this.tenantContextService = tenantContextService;
        this.storageService = storageService;
        this.scratchPath = Paths.get(scratchDir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.scratchPath);
        } catch (IOException e) {
            log.warn("Could not pre-create scratch ZIP directory: {}", this.scratchPath);
        }
    }

    public record CertZipRecord(UUID id, String certificateId, String recipientName) {}

    /**
     * Streams batch certificates on-demand directly into a ZipOutputStream.
     * ZERO permanent PDF files are stored on disk.
     */
    @Transactional(readOnly = true)
    public int streamBatchZip(UUID organizationId, UUID batchJobId, OutputStream outputStream) throws Exception {
        tenantContextService.applyTenantContext(organizationId);

        String sql = "SELECT id, certificate_id, recipient_name FROM certificates " +
                "WHERE batch_job_id = ? AND organization_id = ? AND status = 'ACTIVE' " +
                "ORDER BY created_at ASC";

        List<CertZipRecord> records = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new CertZipRecord(
                        (UUID) rs.getObject("id"),
                        rs.getString("certificate_id"),
                        rs.getString("recipient_name")
                ),
                batchJobId, organizationId
        );

        if (records.isEmpty()) {
            throw new IllegalArgumentException("No active certificates found for batch: " + batchJobId);
        }

        int written = 0;
        try (ZipOutputStream zipOut = new ZipOutputStream(outputStream)) {
            for (CertZipRecord record : records) {
                byte[] pdfBytes = certificateService.renderCertificatePdf(organizationId, record.id());
                String safeName = record.recipientName().replaceAll("[^a-zA-Z0-9.-]", "_");
                String entryName = record.certificateId() + "_" + safeName + ".pdf";

                ZipEntry entry = new ZipEntry(entryName);
                zipOut.putNextEntry(entry);
                zipOut.write(pdfBytes);
                zipOut.closeEntry();
                written++;
            }
            zipOut.finish();
        }

        log.info("Streamed ZIP archive for batch {} containing {} certificates", batchJobId, written);
        return written;
    }

    /**
     * Generates a temporary scratch ZIP on SSD scratch disk, then uploads to Cloudflare R2 / StorageService
     * with a strict 24-hour expiration lifecycle per V2_UPDATE_PLAN.md line 1111.
     */
    @Transactional
    public String generateAndStoreBatchZip(UUID organizationId, UUID batchJobId) throws Exception {
        tenantContextService.applyTenantContext(organizationId);

        Files.createDirectories(scratchPath);
        Path scratchZip = scratchPath.resolve("scratch-" + batchJobId + ".zip");

        try {
            // 1. Stream to local SSD scratch disk to bound memory consumption
            try (FileOutputStream fos = new FileOutputStream(scratchZip.toFile())) {
                streamBatchZip(organizationId, batchJobId, fos);
            }

            // 2. Upload to Cloudflare R2 Object Storage / StorageService
            String assetUrl = storageService.storeBatchZipAsset("batch-" + batchJobId + ".zip", scratchZip);

            // 3. Persist 24-hour TTL in metadata
            Instant expiresAt = Instant.now().plus(24, ChronoUnit.HOURS);
            jdbcTemplate.update(
                    "UPDATE batch_jobs SET zip_file_url = ?, zip_expires_at = ? WHERE id = ? AND organization_id = ?",
                    assetUrl, Timestamp.from(expiresAt), batchJobId, organizationId
            );

            log.info("Stored temporary bulk ZIP archive for batch {} at {} expiring at {}", batchJobId, assetUrl, expiresAt);
            return assetUrl;
        } finally {
            // 4. Ensure local scratch disk file is cleaned up after upload
            try {
                Files.deleteIfExists(scratchZip);
            } catch (Exception ignored) {}
        }
    }

    /**
     * Scheduled hourly cleaner to purge expired temporary ZIP archives and reclaim storage.
     * Uses SKIP LOCKED across multiple application instances to ensure strictly-once deletion.
     */
    @Scheduled(fixedDelay = 3600000)
    @Transactional
    public int purgeExpiredZipFiles() {
        String queryExpired = "SELECT id, zip_file_url FROM batch_jobs " +
                "WHERE zip_expires_at IS NOT NULL AND zip_expires_at < NOW() " +
                "FOR UPDATE SKIP LOCKED";

        List<Map<String, Object>> expiredBatches = adminJdbcTemplate.queryForList(queryExpired);

        int purged = 0;
        for (Map<String, Object> row : expiredBatches) {
            UUID batchId = (UUID) row.get("id");
            String zipUrl = (String) row.get("zip_file_url");

            if (zipUrl != null && !zipUrl.isBlank()) {
                try {
                    storageService.deleteAsset(zipUrl);
                } catch (Exception e) {
                    log.warn("Could not delete expired asset from storage {}: {}", zipUrl, e.getMessage());
                }
            }

            adminJdbcTemplate.update(
                    "UPDATE batch_jobs SET zip_file_url = NULL, zip_expires_at = NULL WHERE id = ?",
                    batchId
            );
            purged++;
        }

        if (purged > 0) {
            log.info("Purged {} expired bulk ZIP archives", purged);
        }
        return purged;
    }
}
