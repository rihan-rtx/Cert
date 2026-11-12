<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="com.certgen.dao.CertificateDAO" %>
<%@ page import="com.certgen.model.Certificate" %>
<%@ page import="java.util.List" %>
<%
    if (session.getAttribute("adminLoggedIn") == null) {
        response.sendRedirect("login.jsp");
        return;
    }
%>
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>View Certificates</title>
    <link href="https://cdn.jsdelivr.net/npm/bootstrap@5.3.0/dist/css/bootstrap.min.css" rel="stylesheet">
    <link href="css/styles.css" rel="stylesheet">
</head>
<body>
    <nav class="navbar navbar-expand-lg navbar-dark bg-dark">
        <div class="container">
            <a class="navbar-brand" href="dashboard.jsp">🎓 Admin Dashboard</a>
            <div class="d-flex">
                <a href="dashboard.jsp" class="btn btn-outline-light me-2">Back</a>
                <a href="LogoutServlet" class="btn btn-outline-danger">Logout</a>
            </div>
        </div>
    </nav>

    <div class="container mt-5">
        <h3 class="mb-4">Generated Certificates</h3>

        <% String success = request.getParameter("success");
           if (success != null && success.equals("generated")) { %>
               <div class="alert alert-success mt-3">Certificate Generated Successfully!</div>
        <% } %>

        <% if (success != null && success.equals("generated_and_emailed")) { %>
               <div class="alert alert-success mt-3">Certificate Generated Successfully! Email Sent.</div>
        <% } %>
        
        <% if (success != null && success.equals("generated_email_failed")) { %>
               <div class="alert alert-warning mt-3">Certificate Generated Successfully, but Email Failed to Send.</div>
        <% } %>
        
        <% if (success != null && success.equals("bulk")) { 
               String count = request.getParameter("count"); 
               String errors = request.getParameter("errors");
               String emailFailures = request.getParameter("emailFailures");
               boolean hasErrors = (errors != null && !errors.equals("0"));
               boolean hasEmailFailures = (emailFailures != null && !emailFailures.equals("0"));
               
               String alertClass = (hasErrors || hasEmailFailures) ? "alert-warning" : "alert-success";
        %>
               <div class="alert <%= alertClass %> mt-3">
                   <strong>Bulk Upload Complete!</strong><br>
                   Successfully generated: <%= count %> certificates.<br>
                   <% if (hasErrors) { %> Failed rows: <%= errors %><br> <% } %>
                   <% if (hasEmailFailures) { %> Failed emails: <%= emailFailures %> <% } %>
               </div>
        <% } %>

        <div class="custom-card">
            <table class="table table-hover mt-3">
                <thead class="table-dark">
                    <tr>
                        <th>ID</th>
                        <th>Name</th>
                        <th>Course</th>
                        <th>Date</th>
                        <th>Certificate Number</th>
                        <th>Action</th>
                    </tr>
                </thead>
                <tbody>
                    <% 
                        CertificateDAO dao = new CertificateDAO();
                        List<Certificate> certs = dao.getAllCertificates();
                        if (certs.isEmpty()) {
                    %>
                    <tr>
                        <td colspan="6" class="text-center">No certificates generated yet.</td>
                    </tr>
                    <% } else {
                           for (Certificate c : certs) {
                    %>
                    <tr>
                        <td><%= c.getId() %></td>
                        <td><%= c.getName() %></td>
                        <td><%= c.getCourse() %></td>
                        <td><%= c.getDate() %></td>
                        <td><strong><%= c.getCertificateId() %></strong></td>
                        <td>
                            <a href="DownloadServlet?certId=<%= c.getCertificateId() %>" class="btn btn-sm btn-primary">Download PDF</a>
                        </td>
                    </tr>
                    <%     }
                       } %>
                </tbody>
            </table>
        </div>
    </div>
</body>
</html>
