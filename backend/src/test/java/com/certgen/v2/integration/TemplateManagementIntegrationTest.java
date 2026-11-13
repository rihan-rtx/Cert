package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.dto.CreateTemplateRequest;
import com.certgen.v2.dto.CreateTemplateVersionRequest;
import com.certgen.v2.dto.LayoutDefinitionDto;
import com.certgen.v2.dto.LayoutElementDto;
import com.certgen.v2.dto.TemplateResponseDto;
import com.certgen.v2.dto.TemplateVersionResponseDto;
import com.certgen.v2.security.JwtTokenService;
import com.certgen.v2.security.TenantContextHolder;
import com.certgen.v2.service.TemplateService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
public class TemplateManagementIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TemplateService templateService;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private ObjectMapper objectMapper;

    private UUID orgA;
    private UUID orgB;
    private String tokenOrgA;
    private String tokenOrgB;

    @BeforeEach
    void setUpOrganizations() {
        orgA = createTestOrganization("Org Alpha", "org-alpha-" + UUID.randomUUID());
        orgB = createTestOrganization("Org Beta", "org-beta-" + UUID.randomUUID());

        UUID userA = UUID.randomUUID();
        UUID userB = UUID.randomUUID();

        tokenOrgA = jwtTokenService.generateTenantToken(userA, orgA, "admin@alpha.com", "ORG_ADMIN");
        tokenOrgB = jwtTokenService.generateTenantToken(userB, orgB, "admin@beta.com", "ORG_ADMIN");
    }

    private LayoutDefinitionDto createValidLayout(String recipientFontSize) {
        LayoutDefinitionDto layout = new LayoutDefinitionDto();
        layout.setCanvasWidth(842);
        layout.setCanvasHeight(595);
        layout.setOrientation("LANDSCAPE");

        List<LayoutElementDto> elements = new ArrayList<>();

        LayoutElementDto nameElem = new LayoutElementDto();
        nameElem.setId("elem_name");
        nameElem.setType("text");
        nameElem.setKey("recipient_name");
        nameElem.setX(0.25f);
        nameElem.setY(0.40f);
        nameElem.setWidth(0.50f);
        nameElem.setHeight(0.08f);
        nameElem.setFontSize(Float.parseFloat(recipientFontSize));
        nameElem.setAlignment("CENTER");
        elements.add(nameElem);

        LayoutElementDto qrElem = new LayoutElementDto();
        qrElem.setId("elem_qr");
        qrElem.setType("qr_code");
        qrElem.setKey("qr_code");
        qrElem.setX(0.80f);
        qrElem.setY(0.75f);
        qrElem.setWidth(0.12f);
        qrElem.setHeight(0.12f);
        elements.add(qrElem);

        layout.setElements(elements);
        return layout;
    }

    @Test
    @DisplayName("Milestone 2: Create Template and Initial Version with RLS enforcement")
    void testCreateTemplateAndInitialVersion() throws Exception {
        CreateTemplateRequest request = new CreateTemplateRequest();
        request.setName("Honor Roll Certificate");
        request.setBackgroundFileUrl("/uploads/templates/sample-bg.pdf");
        request.setBackgroundType("PDF");
        request.setPageWidth(842);
        request.setPageHeight(595);
        request.setOrientation("LANDSCAPE");
        request.setLayout(createValidLayout("28"));

        String requestJson = objectMapper.writeValueAsString(request);

        String responseBody = mockMvc.perform(post("/api/templates")
                        .header("Authorization", "Bearer " + tokenOrgA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").exists())
                .andExpect(jsonPath("$.name").value("Honor Roll Certificate"))
                .andExpect(jsonPath("$.currentVersion.versionNumber").value(1))
                .andExpect(jsonPath("$.currentVersion.layout.elements").isArray())
                .andReturn().getResponse().getContentAsString();

        TemplateResponseDto template = objectMapper.readValue(responseBody, TemplateResponseDto.class);
        assertNotNull(template.id());
        assertNotNull(template.currentVersionId());
        assertEquals(1, template.currentVersion().versionNumber());
    }

    @Test
    @DisplayName("Milestone 2: Immutable Template Versioning (v1 cannot be overwritten, v2 created cleanly)")
    void testImmutableTemplateVersioning() throws Exception {
        // 1. Create template with version 1
        CreateTemplateRequest req1 = new CreateTemplateRequest();
        req1.setName("Course Completion Certificate");
        req1.setBackgroundFileUrl("/uploads/templates/course-v1.pdf");
        req1.setLayout(createValidLayout("24"));

        TenantContextHolder.setTenantId(orgA);
        TemplateResponseDto tpl = templateService.createTemplate(orgA, req1);
        UUID templateId = tpl.id();
        UUID version1Id = tpl.currentVersionId();

        // 2. Add version 2 with updated font size
        CreateTemplateVersionRequest req2 = new CreateTemplateVersionRequest();
        req2.setBackgroundFileUrl("/uploads/templates/course-v2.pdf");
        req2.setLayout(createValidLayout("32")); // updated font size

        String req2Json = objectMapper.writeValueAsString(req2);

        mockMvc.perform(post("/api/templates/" + templateId + "/versions")
                        .header("Authorization", "Bearer " + tokenOrgA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(req2Json))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.versionNumber").value(2))
                .andExpect(jsonPath("$.backgroundFileUrl").value("/uploads/templates/course-v2.pdf"));

        // 3. Verify template list shows current_version pointing to v2
        TemplateResponseDto currentTpl = templateService.getTemplate(orgA, templateId);
        assertEquals(2, currentTpl.currentVersion().versionNumber());
        assertNotEquals(version1Id, currentTpl.currentVersionId());

        // 4. Verify historical version 1 is still preserved and immutable
        TemplateVersionResponseDto v1 = templateService.getTemplateVersion(orgA, templateId, 1);
        assertEquals(1, v1.versionNumber());
        assertEquals("/uploads/templates/course-v1.pdf", v1.backgroundFileUrl());
        assertEquals(24.0f, v1.layout().getElements().get(0).getFontSize());

        // 5. Verify version 2 has new properties
        TemplateVersionResponseDto v2 = templateService.getTemplateVersion(orgA, templateId, 2);
        assertEquals(2, v2.versionNumber());
        assertEquals("/uploads/templates/course-v2.pdf", v2.backgroundFileUrl());
        assertEquals(32.0f, v2.layout().getElements().get(0).getFontSize());
    }

    @Test
    @DisplayName("Milestone 2: Cross-Tenant Isolation ensures Org B cannot access Org A templates")
    void testCrossTenantIsolationOnTemplates() throws Exception {
        // Org A creates a template
        CreateTemplateRequest req = new CreateTemplateRequest();
        req.setName("Org A Exclusive Template");
        req.setBackgroundFileUrl("/uploads/templates/org-a.pdf");
        req.setLayout(createValidLayout("24"));

        TemplateResponseDto tplA = templateService.createTemplate(orgA, req);

        // Org B attempts to get Org A's template by ID -> RLS hides it -> 404 Not Found
        mockMvc.perform(get("/api/templates/" + tplA.id())
                        .header("Authorization", "Bearer " + tokenOrgB))
                .andExpect(status().isNotFound());

        // Org B lists templates - must be empty
        mockMvc.perform(get("/api/templates")
                        .header("Authorization", "Bearer " + tokenOrgB))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @DisplayName("Milestone 2: Soft deletion (Archival) preserves historical version records")
    void testArchiveTemplatePreservesVersions() throws Exception {
        CreateTemplateRequest req = new CreateTemplateRequest();
        req.setName("Archived Diploma");
        req.setBackgroundFileUrl("/uploads/templates/diploma.pdf");
        req.setLayout(createValidLayout("24"));

        TemplateResponseDto tpl = templateService.createTemplate(orgA, req);
        UUID tplId = tpl.id();

        // Archive template
        mockMvc.perform(delete("/api/templates/" + tplId)
                        .header("Authorization", "Bearer " + tokenOrgA))
                .andExpect(status().isNoContent());

        // Verify it no longer appears in default listing
        List<TemplateResponseDto> activeTemplates = templateService.listTemplates(orgA, false);
        assertTrue(activeTemplates.stream().noneMatch(t -> t.id().equals(tplId)));

        // Verify historical version 1 STILL exists in template_versions table
        TemplateVersionResponseDto v1 = templateService.getTemplateVersion(orgA, tplId, 1);
        assertNotNull(v1);
        assertEquals(1, v1.versionNumber());
    }

    @Test
    @DisplayName("Milestone 2: Template Asset Upload and Live Preview Generation")
    void testUploadAssetAndPreview() throws Exception {
        // 1. Create a dummy vector PDF
        byte[] pdfBytes;
        try (PDDocument doc = new PDDocument()) {
            doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            doc.save(baos);
            pdfBytes = baos.toByteArray();
        }

        MockMultipartFile file = new MockMultipartFile(
                "file",
                "diploma_template.pdf",
                "application/pdf",
                pdfBytes
        );

        // Upload asset
        String uploadResponseStr = mockMvc.perform(multipart("/api/templates/upload-asset")
                        .file(file)
                        .header("Authorization", "Bearer " + tokenOrgA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fileUrl").exists())
                .andExpect(jsonPath("$.fileType").value("PDF"))
                .andExpect(jsonPath("$.mediaType").value("application/pdf"))
                .andReturn().getResponse().getContentAsString();

        String fileUrl = objectMapper.readTree(uploadResponseStr).get("fileUrl").asText();

        // 2. Call Preview endpoint with this fileUrl
        String previewJson = "{"
                + "\"backgroundFileUrl\":\"" + fileUrl + "\","
                + "\"backgroundType\":\"PDF\","
                + "\"layout\":" + objectMapper.writeValueAsString(createValidLayout("24")) + ","
                + "\"sampleData\":{\"recipient_name\":\"Dr. Evelyn Reed\",\"course_name\":\"Quantum Computing\"}"
                + "}";

        byte[] previewPdfBytes = mockMvc.perform(post("/api/templates/preview")
                        .header("Authorization", "Bearer " + tokenOrgA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(previewJson))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andReturn().getResponse().getContentAsByteArray();

        assertNotNull(previewPdfBytes);
        assertTrue(previewPdfBytes.length > 0);

        // Verify rendered preview has the sample data
        try (PDDocument doc = Loader.loadPDF(previewPdfBytes)) {
            String extracted = new PDFTextStripper().getText(doc);
            assertTrue(extracted.contains("Dr. Evelyn Reed"));
        }
    }
}
