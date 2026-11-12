package com.certgen.controller;

import com.certgen.dao.CertificateDAO;
import com.certgen.model.Certificate;
import com.certgen.util.IDGenerator;

import com.certgen.dao.TemplateDAO;
import com.certgen.model.Template;
import com.certgen.util.EmailUtil;
import com.certgen.util.PDFGenerator;

import javax.servlet.ServletException;
import javax.servlet.annotation.MultipartConfig;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.Part;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;

@WebServlet("/BulkUploadServlet")
@MultipartConfig
public class BulkUploadServlet extends HttpServlet {

    protected void doPost(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        Part filePart = request.getPart("file");
        if (filePart == null || filePart.getSize() == 0) {
            response.sendRedirect("bulkUpload.jsp?error=empty_file");
            return;
        }

        String templateIdStr = request.getParameter("template_id");
        String enableEmailStr = request.getParameter("enableEmail");

        int templateId = 1;
        if (templateIdStr != null && !templateIdStr.trim().isEmpty()) {
            try {
                templateId = Integer.parseInt(templateIdStr);
            } catch (NumberFormatException e) {
                // Ignore
            }
        }

        boolean enableEmail = "on".equalsIgnoreCase(enableEmailStr) || "true".equalsIgnoreCase(enableEmailStr);

        CertificateDAO dao = new CertificateDAO();
        TemplateDAO templateDAO = new TemplateDAO();
        Template template = templateDAO.getTemplateById(templateId);

        String baseUrl = request.getScheme() + "://" + request.getServerName() + ":" + request.getServerPort()
                + request.getContextPath();
        int successCount = 0;
        int errorCount = 0;
        int emailFailedCount = 0;

        boolean isJavalution = template != null && template.getName() != null
                && template.getName().toLowerCase().contains("jav(a)lution");

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(filePart.getInputStream(), StandardCharsets.UTF_8))) {

            // --- HEADER PARSING ---
            String headerLine = reader.readLine();
            if (headerLine == null) {
                response.sendRedirect("bulkUpload.jsp?error=invalid_format");
                return;
            }

            // Remove BOM and surrounding whitespace
            headerLine = headerLine.trim().replace("\uFEFF", "");

            // Split and clean each header
            String[] headers = headerLine.split(",");
            for (int i = 0; i < headers.length; i++) {
                headers[i] = headers[i]
                        .trim()
                        .replace("\"", "")
                        .replace("\r", "")
                        .replace("\n", "");
            }

            // Debug output
            System.out.println("Parsed CSV Headers:");
            for (String h : headers) {
                System.out.println("  [" + h + "]");
            }

            // Validate headers
            if (isJavalution) {
                if (headers.length < 3 ||
                        !headers[0].equalsIgnoreCase("Name") ||
                        !headers[1].equalsIgnoreCase("Project") ||
                        !headers[2].equalsIgnoreCase("Email")) {
                    System.err.println("Invalid Jav(a)lution CSV headers. Expected: Name, Project, Email");
                    response.sendRedirect("bulkUpload.jsp?error=invalid_format");
                    return;
                }
            } else {
                // Generic: Name, Course/Project, Date, Email — loose matching to handle format variations
                if (headers.length < 4 ||
                        !headers[0].equalsIgnoreCase("Name") ||
                        !headers[3].equalsIgnoreCase("Email")) {
                    System.err.println("Invalid CSV headers. Got: [" + String.join(", ", headers) + "]. Expected: Name, Course, Date, Email");
                    response.sendRedirect("bulkUpload.jsp?error=invalid_format");
                    return;
                }
                // col[1] should be Course or similar, col[2] should start with 'Date'
                if (!headers[2].toLowerCase().startsWith("date")) {
                    System.err.println("Third column must be a Date column. Got: [" + headers[2] + "]");
                    response.sendRedirect("bulkUpload.jsp?error=invalid_format");
                    return;
                }
            }

            // --- DATA ROWS ---
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty())
                    continue;

                // Split and clean each cell
                String[] cols = line.split(",");
                for (int i = 0; i < cols.length; i++) {
                    cols[i] = cols[i].trim().replace("\"", "").replace("\r", "").replace("\n", "");
                }

                String name = "";
                String course = "";
                String dateStr = "";
                String email = "";

                if (isJavalution) {
                    if (cols.length >= 3) {
                        name = cols[0];
                        course = cols[1]; // Project acts as Course
                        email = cols[2];
                        dateStr = new SimpleDateFormat("dd-MM-yyyy").format(new Date()); // Auto-date
                    } else {
                        errorCount++;
                        continue;
                    }
                } else {
                    if (cols.length >= 4) {
                        name = cols[0];
                        course = cols[1];
                        dateStr = cols[2];
                        email = cols[3];
                    } else {
                        errorCount++;
                        continue;
                    }
                }

                if (name.isEmpty() || course.isEmpty() || dateStr.isEmpty()) {
                    errorCount++;
                    continue;
                }

                try {
                    // Support both dd-MM-yyyy and yyyy-MM-dd date formats
                    Date date = null;
                    String[] dateFormats = {"dd-MM-yyyy", "yyyy-MM-dd", "dd/MM/yyyy", "yyyy/MM/dd"};
                    for (String fmt : dateFormats) {
                        try {
                            SimpleDateFormat sdf = new SimpleDateFormat(fmt);
                            sdf.setLenient(false);
                            date = sdf.parse(dateStr);
                            break;
                        } catch (Exception ignored) {}
                    }
                    if (date == null) {
                        System.err.println("Cannot parse date: [" + dateStr + "]. Supported formats: dd-MM-yyyy, yyyy-MM-dd");
                        errorCount++;
                        continue;
                    }
                    String certId = IDGenerator.generateCertificateId();
                    Certificate cert = new Certificate(0, name, course, date, certId, email, templateId);

                    if (dao.addCertificate(cert)) {
                        successCount++;
                        byte[] pdfBytes = PDFGenerator.generatePDF(cert, template, baseUrl, request);
                        if (enableEmail && email != null && !email.isEmpty()) {
                            boolean emailSent = EmailUtil.sendCertificateEmail(email, name, pdfBytes, true);
                            if (!emailSent) {
                                emailFailedCount++;
                            }
                        }
                    } else {
                        errorCount++;
                    }
                } catch (Exception e) {
                    System.err.println("Row parse error: " + e.getMessage());
                    errorCount++;
                }
            }

            response.sendRedirect("viewCertificates.jsp?success=bulk&count=" + successCount + "&errors=" + errorCount
                    + "&emailFailures=" + emailFailedCount);

        } catch (Exception e) {
            e.printStackTrace();
            response.sendRedirect("bulkUpload.jsp?error=processing_error");
        }
    }
}
