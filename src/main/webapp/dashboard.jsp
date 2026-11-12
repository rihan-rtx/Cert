<%@ page contentType="text/html;charset=UTF-8" language="java" %>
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
    <title>Dashboard - Digital Certificate Generator</title>
    <link href="https://cdn.jsdelivr.net/npm/bootstrap@5.3.0/dist/css/bootstrap.min.css" rel="stylesheet">
    <link href="css/styles.css" rel="stylesheet">
</head>
<body>
    <nav class="navbar navbar-expand-lg navbar-dark bg-dark">
        <div class="container">
            <a class="navbar-brand" href="dashboard.jsp">🎓 Admin Dashboard</a>
            <div class="d-flex">
                <a href="LogoutServlet" class="btn btn-outline-danger">Logout</a>
            </div>
        </div>
    </nav>

    <div class="container mt-5">
        <h2 class="mb-4">Welcome, <%= session.getAttribute("username") %>!</h2>
        
        <div class="row text-center mt-5">
            <div class="col-md-3 mb-4">
                <div class="custom-card p-4 h-100">
                    <h5 class="card-title">Single Certificate</h5>
                    <p class="card-text text-muted">Generate a single certificate by filling out a form.</p>
                    <a href="generate.jsp" class="btn btn-primary mt-3">Generate Single</a>
                </div>
            </div>
            
            <div class="col-md-3 mb-4">
                <div class="custom-card p-4 h-100">
                    <h5 class="card-title">Bulk Generation</h5>
                    <p class="card-text text-muted">Upload a CSV file to generate certificates in bulk.</p>
                    <a href="bulkUpload.jsp" class="btn btn-success mt-3">Upload CSV</a>
                </div>
            </div>

            <div class="col-md-3 mb-4">
                <div class="custom-card p-4 h-100">
                    <h5 class="card-title">Manage Templates</h5>
                    <p class="card-text text-muted">Create and manage customizable templates.</p>
                    <a href="templates.jsp" class="btn btn-warning mt-3">Templates</a>
                </div>
            </div>

            <div class="col-md-3 mb-4">
                <div class="custom-card p-4 h-100">
                    <h5 class="card-title">View Certificates</h5>
                    <p class="card-text text-muted">View all the generated certificates from the database.</p>
                    <a href="viewCertificates.jsp" class="btn btn-secondary mt-3">View All</a>
                </div>
            </div>
        </div>
    </div>
</body>
</html>
