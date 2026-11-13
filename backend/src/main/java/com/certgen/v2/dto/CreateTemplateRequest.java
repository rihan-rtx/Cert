package com.certgen.v2.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public class CreateTemplateRequest {

    @NotBlank(message = "Template name is required")
    private String name;

    @NotBlank(message = "Background file URL is required")
    private String backgroundFileUrl;

    private String backgroundType = "PDF"; // PDF, PNG, JPG
    private int pageWidth = 842;
    private int pageHeight = 595;
    private String orientation = "LANDSCAPE";

    @NotNull(message = "Layout definition is required")
    private LayoutDefinitionDto layout;

    public CreateTemplateRequest() {}

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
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

    public int getPageWidth() {
        return pageWidth;
    }

    public void setPageWidth(int pageWidth) {
        this.pageWidth = pageWidth;
    }

    public int getPageHeight() {
        return pageHeight;
    }

    public void setPageHeight(int pageHeight) {
        this.pageHeight = pageHeight;
    }

    public String getOrientation() {
        return orientation;
    }

    public void setOrientation(String orientation) {
        this.orientation = orientation;
    }

    public LayoutDefinitionDto getLayout() {
        return layout;
    }

    public void setLayout(LayoutDefinitionDto layout) {
        this.layout = layout;
    }
}

