package com.certgen.model;

public class Template {
    private int id;
    private String name;
    private String logoPath;
    private String backgroundImage;
    private String contentText;

    public Template() {}

    public Template(int id, String name, String logoPath, String backgroundImage, String contentText) {
        this.id = id;
        this.name = name;
        this.logoPath = logoPath;
        this.backgroundImage = backgroundImage;
        this.contentText = contentText;
    }

    public Template(String name, String logoPath, String backgroundImage, String contentText) {
        this.name = name;
        this.logoPath = logoPath;
        this.backgroundImage = backgroundImage;
        this.contentText = contentText;
    }

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getLogoPath() { return logoPath; }
    public void setLogoPath(String logoPath) { this.logoPath = logoPath; }

    public String getBackgroundImage() { return backgroundImage; }
    public void setBackgroundImage(String backgroundImage) { this.backgroundImage = backgroundImage; }

    public String getContentText() { return contentText; }
    public void setContentText(String contentText) { this.contentText = contentText; }
}
