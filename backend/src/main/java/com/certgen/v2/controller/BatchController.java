package com.certgen.v2.controller;

import com.certgen.v2.dto.BatchJobResponseDto;
import com.certgen.v2.security.TenantContextHolder;
import com.certgen.v2.service.BatchJobService;
import com.certgen.v2.service.BatchQueueWorker;
import com.certgen.v2.service.BatchZipService;
import com.certgen.v2.service.BulkIngestionService;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping
public class BatchController {

    private static final Logger log = LoggerFactory.getLogger(BatchController.class);

    private final BulkIngestionService bulkIngestionService;
    private final BatchJobService batchJobService;
    private final BatchZipService batchZipService;
    private final BatchQueueWorker queueWorker;

    public BatchController(
            BulkIngestionService bulkIngestionService,
            BatchJobService batchJobService,
            BatchZipService batchZipService,
            BatchQueueWorker queueWorker) {
        this.bulkIngestionService = bulkIngestionService;
        this.batchJobService = batchJobService;
        this.batchZipService = batchZipService;
        this.queueWorker = queueWorker;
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

    @GetMapping(value = "/api/batches/{id}/zip", produces = "application/zip")
    public void downloadBatchZip(@PathVariable("id") UUID batchId, HttpServletResponse response) throws Exception {
        UUID tenantId = getAuthenticatedTenantId();
        response.setContentType("application/zip");
        response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"batch-" + batchId + ".zip\"");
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

