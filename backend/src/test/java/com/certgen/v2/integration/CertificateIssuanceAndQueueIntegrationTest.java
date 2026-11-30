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

        a








                                                                // Artifi




                                                            batchId)

        "Asset must be

        String cleanedUrl

        assert
        // 6. Test Batch Failure Recover

        existing certificate for this adminJdbcTemplate.update("DadminJdbcTemplate.update(

        taskId);adminJdbcTemplate.update("UPDATE batch_j

        .header("Authorization","Beare.andExpect(status().isOk()).andExpect(jsonPath("$.rearmedTasks").value(1));

        // Verify task state rearmed with pri
        var taskDetails = adminJdbcTemplate.queryForMap(

        String taskStatus = (String) taskDetails.get("status");

        assertTrue(List.of("PENDING", "PROCESSING", "SUCCESS").contains(taskStatus),
                                "Task should be rearmed (PENDING, PROCESSING, or SUCCESS if picked up by background worker), was: "
                                                + taskStatus);
                assertEquals(20, ((Number) taskDetails.get("priority")).intValue(),
                                "Manual retry tasks must receive priority 20 per specification");
                assertNull(taskDetails.get("error_message"));
        }
}
