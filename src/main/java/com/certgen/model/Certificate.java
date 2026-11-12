package com.certgen.model;

import java.util.Date;

public class Certificate {
    private int id;
    private String name;
    private String course;
    private Date date;
    private String certificateId;
    private String email;
    private int templateId;

    public Certificate() {
    }

    public Certificate(int id, String name, String course, Date date, String certificateId, String email, int templateId) {
        this.id = id;
        this.name = name;
        this.course = course;
        this.date = date;
        this.certificateId = certificateId;
        this.email = email;
        this.templateId = templateId;
    }

    // Constructor without auto-increment ID
    public Certificate(String name, String course, Date date, String certificateId) {
        this.name = name;
        this.course = course;
        this.date = date;
        this.certificateId = certificateId;
    }

    public int getId() {
        return id;
    }

    public void setId(int id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getCourse() {
        return course;
    }

    public void setCourse(String course) {
        this.course = course;
    }

    public Date getDate() {
        return date;
    }

    public void setDate(Date date) {
        this.date = date;
    }

    public String getCertificateId() {
        return certificateId;
    }

    public void setCertificateId(String certificateId) {
        this.certificateId = certificateId;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public int getTemplateId() {
        return templateId;
    }

    public void setTemplateId(int templateId) {
        this.templateId = templateId;
    }
}
