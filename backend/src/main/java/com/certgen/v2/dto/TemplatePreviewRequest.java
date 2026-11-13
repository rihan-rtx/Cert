package com.certgen.v2.dto;

import java.util.Map;
import java.util.UUID;

public class TemplatePreviewRequest {
    private UUID templateVersionId;
    private String backgroundFileUrl;
    private String backgroundType;
    private LayoutDefinitionDto layout;
    private Map<String, String> sampleData;

    public TemplatePreviewRequest() {}

    public UUID getTemplateVersionId() {
        return templateVersionId;
    }

    public void setTemplateVersionId(UUID templateVersionId) {
        this.templateVersionId = templateVersionId;
    }

    public String getBackgroundFileUrl() {
        return backgroundFileUrl;
    }

    public void setBackgroundFileUrl(String backgroundFileUrl) {
        this.backgroundFileUrl = backgroundFileUrl;
    }

    public String getBackgroundType() {
        return backgroundType;
    }

    public void setBackgroundType(String backgroundType) {
        this.backgroundType = backgroundType;
    }

    public LayoutDefinitionDto getLayout() {
        return layout;
    }

    public void setLayout(LayoutDefinitionDto layout) {
        this.layout = layout;
    }

    public Map<String, String> getSampleData() {
        return sampleData;
    }

    public void setSampleData(Map<String, String> sampleData) {
        this.sampleData = sampleData;
    }
}

