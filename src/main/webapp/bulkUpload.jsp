<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="com.certgen.dao.TemplateDAO" %>
<%@ page import="com.certgen.model.Template" %>
<%@ page import="java.util.List" %>
<%
    if (session.getAttribute("adminLoggedIn") == null) {
        response.sendRedirect("login.jsp");
        return;
    }
    TemplateDAO templateDAO = new TemplateDAO();
    List<Template> templates = templateDAO.getAllTemplates();
%>
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>Bulk Upload Certificates</title>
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
        <div class="custom-card mx-auto" style="max-width: 620px;">
            <h3 class="mb-4">Bulk Certificate Generation (CSV)</h3>

            <% String error = request.getParameter("error");
               if (error != null) {
                   if (error.equals("empty_file")) { %>
                       <div class="alert alert-danger">Please select a valid CSV file.</div>
                   <% } else if (error.equals("processing_error")) { %>
                       <div class="alert alert-danger">An error occurred while processing the CSV file. Please check the format and try again.</div>
                   <% } else if (error.equals("invalid_format")) { %>
                       <div class="alert alert-danger">
                           <strong>Invalid CSV format.</strong> Please check your file headers match the expected format for the selected template.
                       </div>
                   <% }
               } %>

            <!-- enctype="multipart/form-data" is crucial for file uploads -->
            <form action="BulkUploadServlet" method="post" enctype="multipart/form-data" id="bulkForm">
                <div class="mb-3">
                    <label class="form-label">Select Template</label>
                    <select name="template_id" class="form-select" id="templateSelect" onchange="updateFormatHint()">
                        <% if (templates != null) {
                               for (Template t : templates) { %>
                        <option value="<%= t.getId() %>" data-name="<%= t.getName().toLowerCase() %>"><%= t.getName() %></option>
                        <%     }
                           } %>
                    </select>
                </div>

                <!-- Dynamic CSV format hint -->
                <div class="alert alert-info py-2 mb-3" id="formatHint">
                    <small id="formatHintText"></small>
                </div>

                <div class="form-check mb-3">
                    <input class="form-check-input" type="checkbox" name="enableEmail" id="enableEmail">
                    <label class="form-check-label" for="enableEmail">
                        Send Certificates via Email
                    </label>
                </div>
                <div class="mb-4 mt-4">
                    <input class="form-control" type="file" name="file" accept=".csv" required>
                </div>
                <button type="submit" class="btn btn-success w-100">Upload and Generate</button>
            </form>
        </div>
    </div>

    <script>
        function updateFormatHint() {
            const select = document.getElementById('templateSelect');
            const selectedOption = select.options[select.selectedIndex];
            const templateName = selectedOption ? selectedOption.getAttribute('data-name') : '';
            const hintEl = document.getElementById('formatHintText');

            if (templateName.includes('jav(a)lution')) {
                hintEl.innerHTML = '<strong>Jav(a)lution format:</strong> <code>Name, Project, Email</code><br>' +
                    '<span class="text-muted">Row 1 is the header row and will be skipped.</span>';
            } else {
                hintEl.innerHTML = '<strong>Standard format:</strong> <code>Name, Course, Date, Email</code><br>' +
                    '<span class="text-muted">Date must be in <code>yyyy-MM-dd</code> format. Row 1 is the header row and will be skipped.</span>';
            }
        }
        // Run on page load to set initial hint
        window.onload = updateFormatHint;
    </script>
</body>
</html>
