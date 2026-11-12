package com.certgen.controller;

import com.certgen.dao.TemplateDAO;
import com.certgen.model.Template;

import javax.servlet.ServletException;
import javax.servlet.annotation.MultipartConfig;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.Part;
import java.io.File;
import java.io.IOException;

@WebServlet("/TemplateServlet")
@MultipartConfig(fileSizeThreshold = 1024 * 1024, maxFileSize = 1024 * 1024 * 5, maxRequestSize = 1024 * 1024 * 5 * 5)
public class TemplateServlet extends HttpServlet {

    private static final String UPLOAD_DIR = "uploads";

    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        String name = request.getParameter("name");
        String contentText = request.getParameter("content_text");

        // Use absolute path for demo stability or getRealPath
        String applicationPath = request.getServletContext().getRealPath("");
        String uploadFilePath = applicationPath + File.separator + UPLOAD_DIR;
        
        File fileSaveDir = new File(uploadFilePath);
        if (!fileSaveDir.exists()) {
            fileSaveDir.mkdirs();
        }

        String logoPath = null;
        Part logoPart = request.getPart("logo");
        if (logoPart != null && logoPart.getSize() > 0) {
            String fileName = getFileName(logoPart);
            if (!isImage(fileName)) {
                response.sendRedirect("templates.jsp?error=invalid_file_type");
                return;
            }
            String fullPath = uploadFilePath + File.separator + fileName;
            logoPart.write(fullPath);
            logoPath = fullPath;
        }

        String bgPath = null;
        Part bgPart = request.getPart("background");
        if (bgPart != null && bgPart.getSize() > 0) {
            String fileName = getFileName(bgPart);
            if (!isImage(fileName)) {
                response.sendRedirect("templates.jsp?error=invalid_file_type");
                return;
            }
            String fullPath = uploadFilePath + File.separator + fileName;
            bgPart.write(fullPath);
            bgPath = fullPath;
        }

        Template template = new Template(name, logoPath, bgPath, contentText);
        TemplateDAO dao = new TemplateDAO();

        if (dao.addTemplate(template)) {
            response.sendRedirect("templates.jsp?success=added");
        } else {
            response.sendRedirect("templates.jsp?error=db_error");
        }
    }

    private String getFileName(Part part) {
        for (String content : part.getHeader("content-disposition").split(";")) {
            if (content.trim().startsWith("filename")) {
                return content.substring(content.indexOf("=") + 2, content.length() - 1);
            }
        }
        return "default.file";
    }

    private boolean isImage(String fileName) {
        if (fileName == null) return false;
        String lowerCaseName = fileName.toLowerCase();
        return lowerCaseName.endsWith(".png") || lowerCaseName.endsWith(".jpg") || lowerCaseName.endsWith(".jpeg");
    }
}
