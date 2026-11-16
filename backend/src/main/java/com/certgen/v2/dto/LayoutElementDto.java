package com.certgen.v2.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public class LayoutElementDto {

    private String id;
    private String type = "text"; // "text", "qr_code", "image"
    private String key; // e.g. "recipient_name", "course_name", "issue_date", "certificate_id", "qr_code"
    private String label;
    private float x; // normalized 0.0 - 1.0
    private float y; // normalized 0.0 - 1.0
    private float width = 0.2f; // normalized or pt
    private float height = 0.05f; // normalized or pt
    private float fontSize = 24.0f;
    private String fontFamily = "HELVETICA";
    private String fontStyle = "NORMAL"; // "NORMAL", "BOLD", "ITALIC", "BOLD_ITALIC"
    private String color = "#000000";
    private String alignment = "LEFT"; // "LEFT", "CENTER", "RIGHT"
    private String sampleValue;
    private String defaultValue;
    private boolean required = false;

    public LayoutElementDto() {
    }

    public LayoutElementDto(String id, String type, String key, String label, float x, float y, float width, float height) {
        this.id = id;
        this.type = type;
        this.key = key;
        this.label = label;
        this.x = x;
        this.y = y;
        this.width = width;
        this.height = height;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getKey() {
        return key;
    }

    public void setKey(String key) {
        this.key = key;
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    public float getX() {
        return x;
    }

    public void setX(float x) {
        this.x = x;
    }

    public float getY() {
        return y;
    }

    public void setY(float y) {
        this.y = y;
    }

    public float getWidth() {
        return width;
    }

    public void setWidth(float width) {
        this.width = width;
    }

    public float getHeight() {
        return height;
    }

    public void setHeight(float height) {
        this.height = height;
    }

    public float getFontSize() {
        return fontSize;
    }

    @JsonAlias({"fontSize", "font_size"})
    public void setFontSize(float fontSize) {
        this.fontSize = fontSize;
    }

    public String getFontFamily() {
        return fontFamily;
    }

    @JsonAlias({"fontFamily", "font_family"})
    public void setFontFamily(String fontFamily) {
        this.fontFamily = fontFamily;
    }

    public String getFontStyle() {
        return fontStyle;
    }

    @JsonAlias({"fontStyle", "font_style"})
    public void setFontStyle(String fontStyle) {
        this.fontStyle = fontStyle;
    }

    @JsonAlias({"font"})
    public void setFont(String font) {
        if (font != null) {
            String lower = font.toLowerCase();
            if (lower.contains("times")) {
                this.fontFamily = "TIMES_ROMAN";
                if (lower.contains("bold") && (lower.contains("italic") || lower.contains("oblique"))) {
                    this.fontStyle = "BOLD_ITALIC";
                } else if (lower.contains("bold")) {
                    this.fontStyle = "BOLD";
                } else if (lower.contains("italic") || lower.contains("oblique")) {
                    this.fontStyle = "ITALIC";
                }
            } else if (lower.contains("helvetica")) {
                this.fontFamily = "HELVETICA";
                if (lower.contains("bold") && (lower.contains("italic") || lower.contains("oblique"))) {
                    this.fontStyle = "BOLD_ITALIC";
                } else if (lower.contains("bold")) {
                    this.fontStyle = "BOLD";
                } else if (lower.contains("italic") || lower.contains("oblique")) {
                    this.fontStyle = "ITALIC";
                }
            } else {
                this.fontFamily = font;
            }
        }
    }

    @JsonAlias({"text"})
    public void setText(String text) {
        this.defaultValue = text;
    }

    public String getColor() {
        return color;
    }

    public void setColor(String color) {
        this.color = color;
    }

    public String getAlignment() {
        return alignment;
    }

    public void setAlignment(String alignment) {
        this.alignment = alignment;
    }

    public String getSampleValue() {
        return sampleValue;
    }

    public void setSampleValue(String sampleValue) {
        this.sampleValue = sampleValue;
    }

    public String getDefaultValue() {
        return defaultValue;
    }

    public void setDefaultValue(String defaultValue) {
        this.defaultValue = defaultValue;
    }

    public boolean isRequired() {
        return required;
    }

    public void setRequired(boolean required) {
        this.required = required;
    }
}

