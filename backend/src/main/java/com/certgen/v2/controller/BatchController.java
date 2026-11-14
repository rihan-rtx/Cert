package com.certgen.v2.controller;

import com.certgen.v2.dto.BatchJobResponseDto;
import com.certgen.v2.dto.JobTaskResponseDto;
import com.certgen.v2.security.TenantContextHolder;
import com.certgen.v2.service.BatchJobService;
import com.certgen.v2.service.BatchQueueWorker;
import com.certgen.v2.service.BatchZipService;
import com.certgen.v2.service.BulkIngestionService;
import com.certgen.v2.service.storage.StorageService;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping
public class BatchController {

    private static final Logger log = LoggerFactory.getLogger(BatchController.class);

    private final BulkIngestionService bulkIngestionService;
    private final BatchJobService batchJobService;
    private final BatchZipService batchZipService;
    private final BatchQueueWorker queueWorker;
    private final StorageService storageService;

    public BatchController(
            BulkIngestionService bulkIngestionService,
            BatchJobService batchJobService,
            BatchZipService batchZipService,
            BatchQueueWorker queueWorker,
            StorageService storageService) {
        this.bulkIngestionService = bulkIngestionService;
        this.batchJobService = batchJobService;
        this.batchZipService = batchZipService;
        this.queueWorker = queueWorker;
        this.storageService = storageService;
    }

    @PostMapping(value = "/api/batches/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<BatchJobResponseDto> uploadSpreadsheet(
            @RequestParam("file") MultipartFile file,
            @RequestParam("templateVersionId") UUID templateVersionId,
            @RequestParam(name = "defaultCourseName", defaultValue = "Professional Certification") String defaultCourseName,
            @RequestParam(name = "duplicatePolicy", defaultValue = "STRICT") String duplicatePolicy) throws Exception {
        UUID tenantId = getAuthenticatedTenantId();
        BatchJobResponseDto response = bulkIngestionService.ingestSpreadsheet(
                tenantId,
                templateVersionId,
                file,
                defaultCourseName,
                duplicatePolicy
        );
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(response);
    }

    @GetMapping("/api/batches")
    public ResponseEntity<List<BatchJobResponseDto>> listBatches() {
        UUID tenantId = getAuthenticatedTenantId();
        return ResponseEntity.ok(batchJobService.listBatches(tenantId));
    }

    @GetMapping("/api/batches/{id}")
    public ResponseEntity<BatchJobResponseDto> getBatch(@PathVariable("id") UUID batchId) {
        UUID tenantId = getAuthenticatedTenantId();
        return ResponseEntity.ok(batchJobService.getBatch(tenantId, batchId));
    }

    @GetMapping("/api/batches/{id}/tasks")
    public ResponseEntity<List<JobTaskResponseDto>> listBatchTasks(
            @PathVariable("id") UUID batchId,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "50") int size) {
        UUID tenantId = getAuthenticatedTenantId();
        return ResponseEntity.ok(batchJobService.listBatchTasks(tenantId, batchId, page, size));
    }

    @PostMapping("/api/batches/{id}/retry-failed")
    public ResponseEntity<Map<String, Object>> retryFailedTasks(@PathVariable("id") UUID batchId) {
        UUID tenantId = getAuthenticatedTenantId();
        int rearmed = batchJobService.retryFailedTasks(tenantId, batchId);
        return ResponseEntity.ok(Map.of("batchId", batchId, "rearmedTasks", rearmed));
    }

    @PostMapping("/api/batches/{id}/prepare-zip")
    public ResponseEntity<BatchJobResponseDto> prepareBatchZip(@PathVariable("id") UUID batchId) throws Exception {
        UUID tenantId = getAuthenticatedTenantId();
        batchZipService.generateAndStoreBatchZip(tenantId, batchId);
        return ResponseEntity.ok(batchJobService.getBatch(tenantId, batchId));
    }

    @GetMapping(value = "/api/batches/{id}/zip", produces = "application/zip")
    public void downloadBatchZip(@PathVariable("id") UUID batchId, HttpServletResponse response) throws Exception {
        UUID tenantId = getAuthenticatedTenantId();
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"batch-" + batchId + ".zip\"");

        BatchJobResponseDto batch = batchJobService.getBatch(tenantId, batchId);
        if (batch.zipFileUrl() != null && batch.zipExpiresAt() != null && batch.zipExpiresAt().isAfter(Instant.now())) {
            try {
                byte[] zipBytes = storageService.loadAsset(batch.zipFileUrl());
                response.getOutputStream().write(zipBytes);
                response.getOutputStream().flush();
                return;
            } catch (Exception e) {
                log.warn("Could not load cached ZIP from storage ({}), falling back to on-demand stream: {}", batch.zipFileUrl(), e.getMessage());
            }
        }

        // On-demand streaming fallback
        batchZipService.streamBatchZip(tenantId, batchId, response.getOutputStream());
    }

    @PostMapping("/api/batches/process-now")
    public ResponseEntity<Integer> triggerQueueProcessing() {
        int processed = queueWorker.pollAndProcessTasks();
        return ResponseEntity.ok(processed);
    }

    private UUID getAuthenticatedTenantId() {
        UUID tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null) {
            throw new IllegalStateException("No active tenant context found for authenticated request.");
        }
        return tenantId;
    }
}
