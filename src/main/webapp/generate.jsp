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
    <title>Generate Certificate</title>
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
        <div class="custom-card mx-auto" style="max-width: 600px;">
            <h3 class="mb-4">Generate Single Certificate</h3>
            
            <% String error = request.getParameter("error");
               if (error != null) { 
                   if (error.equals("invalid_date")) { %>
                       <div class="alert alert-danger">Invalid date format!</div>
                   <% } else if (error.equals("db_error")) { %>
                       <div class="alert alert-danger">Failed to save certificate.</div>
                   <% }
               } %>

<%@ page import="com.certgen.dao.TemplateDAO" %>
<%@ page import="com.certgen.model.Template" %>
<%@ page import="java.util.List" %>
<form action="GenerateCertificateServlet" method="post">
                <div class="mb-3">
                    <label class="form-label">Full Name</label>
                    <input type="text" name="name" class="form-control" required placeholder="John Doe">
                </div>
                <div class="mb-3" id="courseDiv">
                    <label class="form-label">Course / Event Name</label>
                    <input type="text" name="course" id="courseInput" class="form-control" required placeholder="Java Full Stack Development">
                </div>
                <div class="mb-3" id="projectDiv" style="display: none;">
                    <label class="form-label">Project Name</label>
                    <input type="text" name="project" id="projectInput" class="form-control" placeholder="AI Certificate Generator">
                </div>
                <div class="mb-3">
                    <label class="form-label">Date</label>
                    <input type="date" name="date" class="form-control" required>
                </div>
                <div class="mb-3">
                    <label class="form-label">Email Address</label>
                    <input type="email" name="email" class="form-control" placeholder="john@example.com">
                </div>
                <div class="mb-3">
                    <label class="form-label">Select Template</label>
                    <select name="template_id" id="templateSelect" class="form-select">
                        <% 
                           TemplateDAO templateDAO = new TemplateDAO();
                           List<Template> templates = templateDAO.getAllTemplates();
                           if(templates != null) {
                               for(Template t : templates) { 
                        %>
                        <option value="<%= t.getId() %>" data-name="<%= t.getName() %>"><%= t.getName() %></option>
                        <%     }
                           } %>
                    </select>
                </div>
                <script>
                    document.getElementById('templateSelect').addEventListener('change', function() {
                        var selectedOption = this.options[this.selectedIndex];
                        var name = selectedOption.getAttribute('data-name') ? selectedOption.getAttribute('data-name').toLowerCase() : '';
                        var isJavalution = name.includes('jav(a)lution');
                        if (isJavalution) {
                            document.getElementById('courseDiv').style.display = 'none';
                            document.getElementById('courseInput').removeAttribute('required');
                            document.getElementById('projectDiv').style.display = 'block';
                            document.getElementById('projectInput').setAttribute('required', 'required');
                        } else {
                            document.getElementById('courseDiv').style.display = 'block';
                            document.getElementById('courseInput').setAttribute('required', 'required');
                            document.getElementById('projectDiv').style.display = 'none';
                            document.getElementById('projectInput').removeAttribute('required');
                        }
                    });
                    window.addEventListener('load', function() {
                        var select = document.getElementById('templateSelect');
                        if (select) {
                            select.dispatchEvent(new Event('change'));
                        }
                    });
                </script>
                <div class="form-check mb-3">
                    <input class="form-check-input" type="checkbox" name="enableEmail" id="enableEmail">
                    <label class="form-check-label" for="enableEmail">
                        Send Certificate via Email
                    </label>
                </div>
                <button type="submit" class="btn btn-primary w-100 mt-3">Generate Certificate</button>
            </form>
        </div>
    </div>
</body>
</html>
