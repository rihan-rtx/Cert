package com.certgen.v2.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class LayoutDefinitionDto {

    private int canvasWidth = 842; // default A4 landscape (points)
    private int canvasHeight = 595;
    private String orientation = "LANDSCAPE";
    private List<LayoutElementDto> elements = new ArrayList<>();

    public LayoutDefinitionDto() {
    }

    public LayoutDefinitionDto(int canvasWidth, int canvasHeight, String orientation, List<LayoutElementDto> elements) {
        this.canvasWidth = canvasWidth;
        this.canvasHeight = canvasHeight;
        this.orientation = orientation;
        this.elements = elements != null ? elements : new ArrayList<>();
    }

    public int getCanvasWidth() {
        return canvasWidth;
    }

    public void setCanvasWidth(int canvasWidth) {
        this.canvasWidth = canvasWidth;
    }

    public int getCanvasHeight() {
        return canvasHeight;
    }

    public void setCanvasHeight(int canvasHeight) {
        this.canvasHeight = canvasHeight;
    }

    public String getOrientation() {
        return orientation;
    }

    public void setOrientation(String orientation) {
        this.orientation = orientation;
    }

    public List<LayoutElementDto> getElements() {
        return elements;
    }

    public void setElements(List<LayoutElementDto> elements) {
        this.elements = elements != null ? elements : new ArrayList<>();
    }
}

