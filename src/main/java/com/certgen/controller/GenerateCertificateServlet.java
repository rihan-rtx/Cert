package com.certgen.controller;

import com.certgen.dao.CertificateDAO;
import com.certgen.model.Certificate;
import com.certgen.util.IDGenerator;

import com.certgen.dao.TemplateDAO;
import com.certgen.model.Template;
import com.certgen.util.EmailUtil;
import com.certgen.util.PDFGenerator;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;

@WebServlet("/GenerateCertificateServlet")
public class GenerateCertificateServlet extends HttpServlet {
    
    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        String name = request.getParameter("name");
        String course = request.getParameter("course");
        String project = request.getParameter("project");
        if (project != null && !project.trim().isEmpty()) {
            course = project;
        }
        String dateStr = request.getParameter("date");
        String email = request.getParameter("email");
        String templateIdStr = request.getParameter("template_id");
        String enableEmailStr = request.getParameter("enableEmail");
        
        int templateId = 1; // Default
        if (templateIdStr != null && !templateIdStr.trim().isEmpty()) {
            try {
                templateId = Integer.parseInt(templateIdStr);
            } catch (NumberFormatException e) {
                // Ignore
            }
        }
        
        boolean enableEmail = "on".equalsIgnoreCase(enableEmailStr) || "true".equalsIgnoreCase(enableEmailStr);
        
        Date date = null;
        try {
            date = new SimpleDateFormat("yyyy-MM-dd").parse(dateStr);
        } catch (ParseException e) {
            e.printStackTrace();
            response.sendRedirect("generate.jsp?error=invalid_date");
            return;
        }
        
        String certId = IDGenerator.generateCertificateId();
        Certificate cert = new Certificate(0, name, course, date, certId, email, templateId);
        
        CertificateDAO dao = new CertificateDAO();
        if (dao.addCertificate(cert)) {
            // Generate PDF and optionally send email
            TemplateDAO templateDAO = new TemplateDAO();
            Template template = templateDAO.getTemplateById(templateId);
            
            // Build base URL for Verification URL
            String baseUrl = request.getScheme() + "://" + request.getServerName() + ":" + request.getServerPort() + request.getContextPath();
            byte[] pdfBytes = PDFGenerator.generatePDF(cert, template, baseUrl, request);
            
            if (enableEmail && email != null && !email.trim().isEmpty()) {
                boolean emailSent = EmailUtil.sendCertificateEmail(email, name, pdfBytes, true);
                if (emailSent) {
                    response.sendRedirect("viewCertificates.jsp?success=generated_and_emailed");
                } else {
                    response.sendRedirect("viewCertificates.jsp?success=generated_email_failed");
                }
            } else {
                response.sendRedirect("viewCertificates.jsp?success=generated");
            }
        } else {
            response.sendRedirect("generate.jsp?error=db_error");
        }
    }
}
