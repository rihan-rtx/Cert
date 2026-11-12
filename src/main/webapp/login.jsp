<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>Admin Login - Digital Certificate Generator</title>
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

    <div class="container mt-5">
        <div class="auth-container custom-card">
            <h3 class="text-center mb-4">Admin Login</h3>
            
            <% String error = request.getParameter("error");
               if (error != null && error.equals("invalid")) { %>
                <div class="alert alert-danger">Invalid Username or Password!</div>
            <% } %>

            <% String msg = request.getParameter("msg");
               if (msg != null && msg.equals("loggedout")) { %>
                <div class="alert alert-success">Successfully logged out.</div>
            <% } %>

            <form action="LoginServlet" method="post">
                <div class="mb-3">
                    <label class="form-label">Username</label>
                    <input type="text" name="username" class="form-control" required>
                </div>
                <div class="mb-3">
                    <label class="form-label">Password</label>
                    <input type="password" name="password" class="form-control" required>
                </div>
                <button type="submit" class="btn btn-primary w-100">Login</button>
            </form>
        </div>
    </div>
</body>
</html>
