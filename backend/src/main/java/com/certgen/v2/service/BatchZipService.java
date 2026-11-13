package com.certgen.v2.service;

import com.certgen.v2.security.TenantContextService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.io.OutputStream;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Service
public class BatchZipService {

    private static final Logger log = LoggerFactory.getLogger(BatchZipService.class);

    private final JdbcTemplate jdbcTemplate;
    private final CertificateIssuanceService certificateService;
    private final TenantContextService tenantContextService;

    public BatchZipService(
            JdbcTemplate jdbcTemplate,
            CertificateIssuanceService certificateService,
            TenantContextService tenantContextService) {
        this.jdbcTemplate = jdbcTemplate;
        this.certificateService = certificateService;
        this.tenantContextService = tenantContextService;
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
}

