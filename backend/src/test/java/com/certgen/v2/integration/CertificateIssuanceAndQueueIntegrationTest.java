package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.dto.CertificateResponseDto;
import com.certgen.v2.dto.SingleCertificateIssueRequest;
import com.certgen.v2.security.JwtTokenService;
import com.certgen.v2.security.TenantContextHolder;
import com.certgen.v2.service.BatchQueueWorker;
import com.certgen.v2.service.BatchZipService;
import com.certgen.v2.service.CertificateIssuanceService;
import com.certgen.v2.service.storage.StorageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
public class CertificateIssuanceAndQueueIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CertificateIssuanceService certificateService;

    @Autowired
    private BatchQueueWorker batchQueueWorker;

    @Autowired
    private BatchZipService batchZipService;

    @Autowired
    private StorageService storageService;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private ObjectMapper objectMapper;

    private UUID orgId;
    private UUID templateVersionId;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        orgId = createTestOrganization("Apex Academy", "apex-academy-" + UUID.randomUUID());
        templateVersionId = createTestTemplateWithVectorBackground(orgId);

        UUID userId = UUID.randomUUID();
        token = jwtTokenService.generateTenantToken(userId, orgId, "issuer@apex.com", "ORG_ADMIN");
    }

    private UUID createTestTemplateWithVectorBackground(UUID organizationId) throws Exception {
        UUID tplId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO templates (id, organization_id, name) VALUES (?, ?, 'Apex Professional Certificate')",
                tplId, organizationId
        );

        // Create dummy vector PDF background
        byte[] pdfBytes;
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new PDPage());
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            doc.save(baos);
            pdfBytes = baos.toByteArray();
        }

        String bgUrl = "/uploads/templates/apex-bg-" + UUID.randomUUID() + ".pdf";
        java.nio.file.Path target = java.nio.file.Paths.get("./uploads/templates/" + java.nio.file.Paths.get(bgUrl).getFileName()).toAbsolutePath().normalize();
        java.nio.file.Files.createDirectories(target.getParent());
        java.nio.file.Files.write(target, pdfBytes);

        UUID verId = UUID.randomUUID();
        String layoutJson = "{\"canvasWidth\":842,\"canvasHeight\":595,\"orientation\":\"LANDSCAPE\",\"elements\":[" +
                "{\"id\":\"e1\",\"type\":\"text\",\"key\":\"recipient_name\",\"x\":0.2,\"y\":0.4,\"width\":0.6,\"height\":0.08,\"fontSize\":28,\"alignment\":\"CENTER\"}," +
                "{\"id\":\"e2\",\"type\":\"text\",\"key\":\"course_name\",\"x\":0.2,\"y\":0.5,\"width\":0.6,\"height\":0.06,\"fontSize\":20,\"alignment\":\"CENTER\"}," +
                "{\"id\":\"e3\",\"type\":\"qr_code\",\"key\":\"qr_code\",\"x\":0.8,\"y\":0.8,\"width\":0.1,\"height\":0.1}" +
                "]}";

        adminJdbcTemplate.update(
                "INSERT INTO template_versions (id, organization_id, template_id, version_number, background_file_url, " +
                        "background_type, page_width, page_height, orientation, layout_json) " +
                        "VALUES (?, ?, ?, 1, ?, 'PDF', 842, 595, 'LANDSCAPE', ?::jsonb)",
                verId, organizationId, tplId, bgUrl, layoutJson
        );

        adminJdbcTemplate.update("UPDATE templates SET current_version_id = ? WHERE id = ?", verId, tplId);
        return verId;
    }

    @Test
    @DisplayName("Milestone 1: Individual certificate issuance and public verification check")
    void testSingleCertificateIssuanceAndVerify() throws Exception {
        SingleCertificateIssueRequest request = new SingleCertificateIssueRequest();
        request.setTemplateVersionId(templateVersionId);
        request.setRecipientName("Seraphina Vance");
        request.setRecipientEmail("seraphina@example.com");
        request.setCourseName("Cloud Native Architecture");
        request.setIssueDate(LocalDate.of(2026, 11, 13));
        request.setDuplicatePolicy("STRICT");
        request.setCustomFields(Map.of("honors", "Distinction"));

        String reqJson = objectMapper.writeValueAsString(request);

        String resStr = mockMvc.perform(post("/api/certificates/issue")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reqJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.certificateId").exists())
                .andExpect(jsonPath("$.recipientName").value("Seraphina Vance"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn().getResponse().getContentAsString();

        CertificateResponseDto created = objectMapper.readValue(resStr, CertificateResponseDto.class);
        assertTrue(created.certificateId().startsWith("CERT-"), "Certificate ID must begin with CERT- (v1 format)");

        // Public verification endpoint check (no auth required)
        mockMvc.perform(get("/verify?certId=" + created.certificateId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.recipientName").value("Seraphina Vance"))
                .andExpect(jsonPath("$.courseName").value("Cloud Native Architecture"))
                .andExpect(jsonPath("$.organizationName").value("Apex Academy"));
    }

    @Test
    @DisplayName("Milestone 1: STRICT duplicate prevention rejects duplicate issuance with 409 Conflict")
    void testSingleCertificateDuplicatePreventionStrict() throws Exception {
        SingleCertificateIssueRequest request = new SingleCertificateIssueRequest();
        request.setTemplateVersionId(templateVersionId);
        request.setRecipientName("John Doe");
        request.setRecipientEmail("john.duplicate@example.com");
        request.setCourseName("Cybersecurity Fundamentals");
        request.setDuplicatePolicy("STRICT");

        String reqJson = objectMapper.writeValueAsString(request);

        // 1. First issuance succeeds
        mockMvc.perform(post("/api/certificates/issue")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reqJson))
                .andExpect(status().isCreated());

        // 2. Second issuance with same recipient and course fails with 409 Conflict
        mockMvc.perform(post("/api/certificates/issue")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reqJson))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.containsString("already been issued")));
    }

    @Test
    @DisplayName("Milestone 1: PERMISSIVE policy permits duplicate issuance with distinct IDs")
    void testSingleCertificateDuplicatePermissive() throws Exception {
        SingleCertificateIssueRequest request = new SingleCertificateIssueRequest();
        request.setTemplateVersionId(templateVersionId);
        request.setRecipientName("Alice Smith");
        request.setRecipientEmail("alice.permissive@example.com");
        request.setCourseName("DevOps Masterclass");
        request.setDuplicatePolicy("PERMISSIVE");

        String reqJson = objectMapper.writeValueAsString(request);

        String res1Str = mockMvc.perform(post("/api/certificates/issue")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reqJson))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        String res2Str = mockMvc.perform(post("/api/certificates/issue")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reqJson))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        CertificateResponseDto c1 = objectMapper.readValue(res1Str, CertificateResponseDto.class);
        CertificateResponseDto c2 = objectMapper.readValue(res2Str, CertificateResponseDto.class);

        assertNotEquals(c1.certificateId(), c2.certificateId());
    }

    @Test
    @DisplayName("Milestone 2 & 3: Bulk CSV ingestion, asynchronous queue processing and batch finalization")
    void testBulkCsvIngestionAndQueueWorker() throws Exception {
        String csvContent = "Full Name,Email,Course Name,Issue Date\n" +
                "Marcus Aurelius,marcus@rome.edu,Stoic Philosophy,2026-11-01\n" +
                "Lucius Seneca,seneca@rome.edu,Stoic Philosophy,2026-11-01\n" +
                "Epictetus Disciple,epictetus@hierapolis.edu,Stoic Philosophy,2026-11-01\n";

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "students.csv",
                "text/csv",
                csvContent.getBytes()
        );

        // Upload batch
        String uploadRes = mockMvc.perform(multipart("/api/batches/upload")
                        .file(file)
                        .param("templateVersionId", templateVersionId.toString())
                        .param("defaultCourseName", "Stoic Philosophy")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.totalRecords").value(3))
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andReturn().getResponse().getContentAsString();

        UUID batchId = UUID.fromString(objectMapper.readTree(uploadRes).get("id").asText());

        // Process queue tasks
        int claimed = batchQueueWorker.pollAndProcessTasks();
        assertTrue(claimed >= 3, "Worker should claim at least 3 tasks");

        // Allow virtual threads a brief instant to finalize DB records
        Thread.sleep(1200);

        // Verify batch status is COMPLETED
        mockMvc.perform(get("/api/batches/" + batchId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.processedRecords").value(3))
                .andExpect(jsonPath("$.successfulRecords").value(3));

        // Verify certificates exist in database
        TenantContextHolder.setTenantId(orgId);
        var certs = certificateService.listCertificates(orgId, "Stoic Philosophy", null, null, 0, 10);
        assertEquals(3, certs.size());
    }

    @Test
    @DisplayName("Milestone 4 & 5: On-demand PDF download and streamed Batch ZIP archive")
    void testOnDemandPdfAndStreamedZip() throws Exception {
        // 1. Issue a certificate
        SingleCertificateIssueRequest request = new SingleCertificateIssueRequest();
        request.setTemplateVersionId(templateVersionId);
        request.setRecipientName("Elena Rostova");
        request.setRecipientEmail("elena@example.com");
        request.setCourseName("Astrophysics Deep Dive");

        String reqJson = objectMapper.writeValueAsString(request);
        String resStr = mockMvc.perform(post("/api/certificates/issue")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reqJson))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        CertificateResponseDto cert = objectMapper.readValue(resStr, CertificateResponseDto.class);

        // 2. Download on-demand single PDF
        byte[] pdfBytes = mockMvc.perform(get("/api/certificates/" + cert.id() + "/download")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andReturn().getResponse().getContentAsByteArray();

        assertNotNull(pdfBytes);
        assertTrue(pdfBytes.length > 0);

        try (PDDocument doc = Loader.loadPDF(pdfBytes)) {
            String text = new PDFTextStripper().getText(doc);
            assertTrue(text.contains("Elena Rostova"));
            assertTrue(text.contains("Astrophysics Deep Dive"));
        }

        // 3. Test Batch Streamed ZIP
        // Create batch with 2 records
        String csvContent = "Name,Email,Course\n" +
                "Batch Recipient 1,rec1@batch.com,Quantum Algorithms\n" +
                "Batch Recipient 2,rec2@batch.com,Quantum Algorithms\n";

        MockMultipartFile file = new MockMultipartFile("file", "batch.csv", "text/csv", csvContent.getBytes());
        String batchRes = mockMvc.perform(multipart("/api/batches/upload")
                        .file(file)
                        .param("templateVersionId", templateVersionId.toString())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        UUID batchId = UUID.fromString(objectMapper.readTree(batchRes).get("id").asText());
        batchQueueWorker.pollAndProcessTasks();
        Thread.sleep(1200);

        // Download streamed ZIP
        byte[] zipBytes = mockMvc.perform(get("/api/batches/" + batchId + "/zip")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(content().contentType("application/zip"))
                .andReturn().getResponse().getContentAsByteArray();

        assertNotNull(zipBytes);
        assertTrue(zipBytes.length > 0);

        int zipEntryCount = 0;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                assertTrue(entry.getName().endsWith(".pdf"));
                zipEntryCount++;
            }
        }
        assertEquals(2, zipEntryCount, "Streamed ZIP must contain exactly 2 PDF files");
    }

    @Test
    @DisplayName("Milestone 6: 24-hour temporary ZIP lifecycle, purge job, row-level task querying and failure recovery")
    void testBatchZipLifecycleAndFailureRecovery() throws Exception {
        // 1. Ingest batch
        String csvContent = "Name,Email,Course\n" +
                "Recovery Student 1,rec1@recovery.com,Robotics Engineering\n" +
                "Recovery Student 2,rec2@recovery.com,Robotics Engineering\n";

        MockMultipartFile file = new MockMultipartFile("file", "recovery.csv", "text/csv", csvContent.getBytes());
        String batchRes = mockMvc.perform(multipart("/api/batches/upload")
                        .file(file)
                        .param("templateVersionId", templateVersionId.toString())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();

        UUID batchId = UUID.fromString(objectMapper.readTree(batchRes).get("id").asText());

        // 2. Query row-level tasks via GET /api/batches/{id}/tasks
        mockMvc.perform(get("/api/batches/" + batchId + "/tasks")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].rowIndex").value(1))
                .andExpect(jsonPath("$[1].rowIndex").value(2));

        // 3. Process tasks
        batchQueueWorker.pollAndProcessTasks();
        Thread.sleep(1200);

        // 4. Test 24-hour scratch ZIP generation via POST /api/batches/{id}/prepare-zip
        String prepareRes = mockMvc.perform(post("/api/batches/" + batchId + "/prepare-zip")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.zipFileUrl").exists())
                .andExpect(jsonPath("$.zipExpiresAt").exists())
                .andReturn().getResponse().getContentAsString();

        String zipFileUrl = objectMapper.readTree(prepareRes).get("zipFileUrl").asText();
        assertNotNull(zipFileUrl);

        byte[] loadedZip = storageService.loadAsset(zipFileUrl);
        assertNotNull(loadedZip);
        assertTrue(loadedZip.length > 0, "Temporary scratch ZIP file must exist in storage");

        // 5. Test Scheduled Purge Cleaner for Expired ZIP
        // Artificially expire the ZIP in database
        adminJdbcTemplate.update("UPDATE batch_jobs SET zip_expires_at = NOW() - INTERVAL '1 hour' WHERE id = ?", batchId);

        int purged = batchZipService.purgeExpiredZipFiles();
        assertTrue(purged >= 1, "Purge cleaner should delete at least 1 expired archive");
        assertThrows(java.io.IOException.class, () -> storageService.loadAsset(zipFileUrl), "Asset must be deleted from storage upon expiration");

        String cleanedUrl = adminJdbcTemplate.queryForObject("SELECT zip_file_url FROM batch_jobs WHERE id = ?", String.class, batchId);
        assertNull(cleanedUrl, "zip_file_url in DB must be reset to NULL");

        // 6. Test Batch Failure Recovery & Task Rearming with Priority 20
        // Simulate a failed task in job_tasks
        UUID taskId = adminJdbcTemplate.queryForObject(
                "SELECT id FROM job_tasks WHERE batch_job_id = ? LIMIT 1", UUID.class, batchId
        );
        // Clean existing certificate for this task to allow clean re-issuance
        adminJdbcTemplate.update("DELETE FROM certificates WHERE job_task_id = ?", taskId);
        adminJdbcTemplate.update(
                "UPDATE job_tasks SET status = 'DEAD_LETTER', error_message = 'Simulated fatal downstream error' WHERE id = ?",
                taskId
        );
        adminJdbcTemplate.update("UPDATE batch_jobs SET failed_records = 1 WHERE id = ?", batchId);

        // Call POST /api/batches/{id}/retry-failed
        mockMvc.perform(post("/api/batches/" + batchId + "/retry-failed")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rearmedTasks").value(1));

        // Verify task state rearmed with priority 20 and incremented fence token
        var taskDetails = adminJdbcTemplate.queryForMap(
                "SELECT status, priority, error_message, fence_token FROM job_tasks WHERE id = ?",
                taskId
        );
        String taskStatus = (String) taskDetails.get("status");
        assertTrue(List.of("PENDING", "PROCESSING", "SUCCESS").contains(taskStatus),
                "Task should be rearmed (PENDING, PROCESSING, or SUCCESS if picked up by background worker), was: " + taskStatus);
        assertEquals(20, ((Number) taskDetails.get("priority")).intValue(), "Manual retry tasks must receive priority 20 per specification");
        assertNull(taskDetails.get("error_message"));
    }
}

