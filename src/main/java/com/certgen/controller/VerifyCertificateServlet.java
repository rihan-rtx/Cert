package com.certgen.controller;

import com.certgen.dao.CertificateDAO;
import com.certgen.model.Certificate;

import javax.servlet.ServletException;
import javax.servlet.annotation.WebServlet;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;

@WebServlet("/verify")
public class VerifyCertificateServlet extends HttpServlet {
    
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        String certId = request.getParameter("certId");
        
        CertificateDAO dao = new CertificateDAO();
        Certificate cert = dao.getCertificateById(certId);
        
        if (cert != null) {
            request.setAttribute("certificate", cert);
            request.getRequestDispatcher("verifyResult.jsp").forward(request, response);
        } else {
            response.sendRedirect("index.jsp?error=invalid_id");
        }
    }
}
