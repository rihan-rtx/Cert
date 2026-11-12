package com.certgen.controller;

import com.certgen.dao.CertificateDAO;
import com.certgen.model.Certificate;
import com.certgen.dao.TemplateDAO;
import com.certgen.model.Template;
import com.certgen.util.PDFGenerator;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;

@WebServlet("/DownloadServlet")
public class DownloadServlet extends HttpServlet {
    
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        String certId = request.getParameter("certId");
        
        CertificateDAO dao = new CertificateDAO();
        Certificate cert = dao.getCertificateById(certId);
        
        if (cert != null) {
            TemplateDAO templateDAO = new TemplateDAO();
            Template template = templateDAO.getTemplateById(cert.getTemplateId() > 0 ? cert.getTemplateId() : 1);
            String baseUrl = request.getScheme() + "://" + request.getServerName() + ":" + request.getServerPort() + request.getContextPath();
            
            byte[] pdfBytes = PDFGenerator.generatePDF(cert, template, baseUrl, request);
            
            response.setContentType("application/pdf");
            response.setHeader("Content-Disposition", "attachment; filename=" + cert.getCertificateId() + ".pdf");
            response.setContentLength(pdfBytes.length);
            
            try (OutputStream os = response.getOutputStream()) {
                os.write(pdfBytes);
                os.flush();
            }
        } else {
            response.sendRedirect("viewCertificates.jsp?error=not_found");
        }
    }
}
