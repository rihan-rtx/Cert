<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="com.certgen.model.Certificate" %>
<%
    Certificate cert = (Certificate) request.getAttribute("certificate");
    if (cert == null) {
        response.sendRedirect("index.jsp");
        return;
    }
%>
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>Verification Result</title>
    <link href="https://cdn.jsdelivr.net/npm/bootstrap@5.3.0/dist/css/bootstrap.min.css" rel="stylesheet">
    <link href="css/styles.css" rel="stylesheet">
</head>
<body>
    <nav class="navbar navbar-expand-lg navbar-dark bg-dark">
        <div class="container">
            <a class="navbar-brand" href="index.jsp">🎓 Digital Certificate Generator</a>
            <div class="d-flex">
                <a href="index.jsp" class="btn btn-outline-light">Home</a>
            </div>
        </div>
    </nav>

    <div class="container text-center mt-5">
        <div class="card shadow-lg mx-auto border-success" style="max-width: 600px; border-width: 2px;">
            <div class="card-header bg-success text-white py-3">
                <h3 class="mb-0"><i class="bi bi-check-circle-fill"></i> ✅ Valid Certificate!</h3>
            </div>
            <div class="card-body p-4">
                <h5 class="text-muted mb-4">Official Certificate Details</h5>
                
                <table class="table table-borderless text-start fs-5">
                    <tbody>
                        <tr>
                            <th scope="row" class="text-muted">Certificate ID:</th>
                            <td class="fw-bold font-monospace"><%= cert.getCertificateId() %></td>
                        </tr>
                        <tr>
                            <th scope="row" class="text-muted">Recipient Name:</th>
                            <td class="fw-bold"><%= cert.getName() %></td>
                        </tr>
                        <tr>
                            <th scope="row" class="text-muted">Course/Event:</th>
                            <td><%= cert.getCourse() %></td>
                        </tr>
                        <tr>
                            <th scope="row" class="text-muted">Issue Date:</th>
                            <td><%= cert.getDate() %></td>
                        </tr>
                    </tbody>
                </table>
                
                <a href="DownloadServlet?certId=<%= cert.getCertificateId() %>" class="btn btn-success w-100 mt-4 btn-lg">Download PDF Certificate</a>
            </div>
        </div>
    </div>
</body>
</html>
