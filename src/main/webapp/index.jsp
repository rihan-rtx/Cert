<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>Digital Certificate Generator</title>
    <!-- Bootstrap CSS -->
    <link href="https://cdn.jsdelivr.net/npm/bootstrap@5.3.0/dist/css/bootstrap.min.css" rel="stylesheet">
    <link href="css/styles.css" rel="stylesheet">
</head>
<body>
    
    <nav class="navbar navbar-expand-lg navbar-dark bg-dark">
        <div class="container">
            <a class="navbar-brand" href="index.jsp">🎓 Digital Certificate Generator</a>
            <div class="d-flex">
                <a href="login.jsp" class="btn btn-outline-light">Admin Login</a>
            </div>
        </div>
    </nav>

    <div class="container text-center mt-5">
        <h1 class="mb-4">Welcome to Digital Certificate Generator</h1>
        <p class="lead">Verify the authenticity of a certificate below.</p>
        
        <div class="custom-card mx-auto" style="max-width: 600px;">
            <h4 class="mb-4">Certificate Verification</h4>
            
            <% String error = request.getParameter("error");
               if (error != null && error.equals("invalid_id")) { %>
                <div class="alert alert-danger">Invalid Certificate ID. Record not found.</div>
            <% } %>

            <form action="verify" method="get">
                <div class="mb-3">
                    <input type="text" name="certId" class="form-control form-control-lg" placeholder="Enter Certificate ID (e.g. CERT-A1B2C3D4)" required>
                </div>
                <button type="submit" class="btn btn-primary btn-lg w-100">Verify</button>
            </form>
        </div>
    </div>

</body>
</html>
