<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="com.certgen.dao.TemplateDAO" %>
<%@ page import="com.certgen.model.Template" %>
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
    <title>Manage Templates</title>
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
        <h3 class="mb-4">Manage Templates</h3>

        <% String success = request.getParameter("success");
           if (success != null && success.equals("added")) { %>
               <div class="alert alert-success mt-3">Template successfully added!</div>
        <% } %>
        <% String error = request.getParameter("error");
           if (error != null) { 
               if (error.equals("db_error")) { %>
                   <div class="alert alert-danger mt-3">Failed to add template.</div>
            <% } else if (error.equals("invalid_file_type")) { %>
                   <div class="alert alert-danger mt-3">Invalid file type. Only PNG, JPG, and JPEG images are allowed.</div>
            <% }
           } %>

        <div class="row">
            <div class="col-md-5">
                <div class="custom-card">
                    <h4>Add New Template</h4>
                    <form action="TemplateServlet" method="post" enctype="multipart/form-data">
                        <div class="mb-3">
                            <label class="form-label">Template Name</label>
                            <input type="text" name="name" class="form-control" required placeholder="e.g., Summer Hackathon">
                        </div>
                        <div class="mb-3">
                            <label class="form-label">Content Text</label>
                            <textarea name="content_text" class="form-control" rows="2" placeholder="e.g., This is proudly presented to..."></textarea>
                        </div>
                        <div class="mb-3">
                            <label class="form-label">Company Logo (Optional)</label>
                            <input type="file" name="logo" class="form-control" accept="image/*">
                        </div>
                        <div class="mb-3">
                            <label class="form-label">Background Image (Optional)</label>
                            <input type="file" name="background" class="form-control" accept="image/*">
                        </div>
                        <button type="submit" class="btn btn-primary w-100">Add Template</button>
                    </form>
                </div>
            </div>

            <div class="col-md-7">
                <div class="custom-card">
                    <h4>Existing Templates</h4>
                    <table class="table table-hover mt-3">
                        <thead class="table-dark">
                            <tr>
                                <th>ID</th>
                                <th>Name</th>
                                <th>Content Text</th>
                            </tr>
                        </thead>
                        <tbody>
                            <% 
                                TemplateDAO dao = new TemplateDAO();
                                List<Template> templates = dao.getAllTemplates();
                                if (templates == null || templates.isEmpty()) {
                            %>
                            <tr>
                                <td colspan="3" class="text-center">No templates available.</td>
                            </tr>
                            <% } else {
                                   for (Template t : templates) {
                            %>
                            <tr>
                                <td><%= t.getId() %></td>
                                <td><%= t.getName() %></td>
                                <td><%= t.getContentText() %></td>
                            </tr>
                            <%     }
                               } %>
                        </tbody>
                    </table>
                </div>
            </div>
        </div>
    </div>
</body>
</html>
