# Digital Certificate Generator - Project Report

## Abstract
The **Digital Certificate Generator** is a comprehensive web-based application developed to streamline the issuance and verification of digital certificates. Leveraging the power of Java Servlets, JSP, and MySQL, the system automates the creation of personalized PDF certificates featuring unique identifiers and QR codes. It supports both individual generation and bulk processing via CSV uploads, integrated with automated email delivery. A public verification portal ensures the authenticity of issued credentials, providing a secure and scalable solution for modern certification needs.

---

## Introduction
In educational and corporate environments, manual certificate generation is a labor-intensive process prone to typographical errors and forgery. The Digital Certificate Generator addresses these challenges by providing:
- **Efficiency**: Bulk generation reduces manual effort by over 90%.
- **Security**: Unique Certificate IDs and QR codes linked to a central database prevent tampering.
- **Accessibility**: Recipients receive certificates directly in their email.
- **Verification**: Third-party entities can instantly verify certificate validity online.

---

## Methodology
The project follows the **Model-View-Controller (MVC)** architectural pattern to ensure modularity and ease of maintenance.

1.  **Model**: Defines the data structure (Certificate, Template, Admin) and handles database interactions via Data Access Objects (DAOs).
2.  **View**: Provides a responsive user interface using JSP, CSS, and JavaScript, ensuring a seamless experience across devices.
3.  **Controller**: Java Servlets manage the flow of data, process user requests (login, upload, generate), and coordinate between the Model and View layers.

---

## Workflow Diagram
```mermaid
flowchart TD
    A[Admin Login] --> B{Authenticated?}
    B -- No --> A
    B -- Yes --> C[Admin Dashboard]
    C --> D[Single Generation]
    C --> E[Bulk Upload CSV]
    D --> F[Process Data]
    E --> F
    F --> G[Generate Unique ID & QR Code]
    G --> H[Generate PDF Certificate]
    H --> I[Store in MySQL DB]
    I --> J[Send Email to Recipient]
    J --> K[View/Download Certificate]
    L[Public User] --> M[Verification Portal]
    M --> N[Enter Certificate ID/Scan QR]
    N --> O{Valid?}
    O -- Yes --> P[Display Certificate Details]
    O -- No --> Q[Display Error: Invalid ID]
```

---

## System Architecture
```mermaid
graph TD
    Client[Browser: Admin/User] <--> WebServer[Apache Tomcat]
    subgraph application_logic [Application Logic]
        WebServer <--> Servlets[Java Servlets: Controller]
        Servlets <--> JSP[JSP Pages: View]
        Servlets <--> DAOs[DAO Classes: Model]
    end
    DAOs <--> DB[(MySQL Database)]
    subgraph external_services [External Services]
        Servlets --> SMTP[SMTP Server: JavaMail]
        Servlets --> iText[iText Library: PDF Gen]
        Servlets --> ZXing[ZXing: QR Code Gen]
    end
```

---

## Project Timeline
```mermaid
gantt
    title Digital Certificate Generator Development Schedule
    dateFormat  YYYY-MM-DD
    section Planning
    Requirement Analysis      :a1, 2026-04-10, 3d
    System Design             :after a1, 4d
    section Development
    Database Implementation   :2026-04-17, 3d
    Backend DAO & Utils       :after a2, 5d
    Servlet Controller Logic  :2026-04-22, 6d
    Frontend JSP/CSS          :2026-04-25, 5d
    section Testing
    Integration Testing       :2026-05-01, 3d
    Bug Fixing & Polish       :2026-05-03, 2d
    section Delivery
    Final Report              :2026-05-04, 1d
```

---

## Technical Stack
- **Frontend**: HTML5, CSS3, JavaScript, JSP (Java Server Pages)
- **Backend**: Java 11, Servlets (Controller Logic)
- **Database**: MySQL 8.0
- **Build & Dependency Management**: Apache Maven
- **Core Libraries**:
    - **iText PDF**: High-fidelity PDF generation with image overlays.
    - **ZXing**: QR Code generation for instant verification.
    - **OpenCSV**: Parsing complex CSV datasets for bulk processing.
    - **JavaMail API**: Automated email delivery of certificates.
    - **JDBC**: Database connectivity and transaction management.

---

## Database Schema
The database `cert_gen` consists of three primary tables:

### 1. `admin`
Stores administrative credentials for secure dashboard access.
- `username`: VARCHAR(50) [PK]
- `password`: VARCHAR(255)

### 2. `certificates`
The core table storing issued certificate data.
- `id`: INT [AI, PK]
- `name`: VARCHAR(255) (Participant Name)
- `course`: VARCHAR(255) (Project/Course Title)
- `date`: DATE (Issue Date)
- `certificate_id`: VARCHAR(50) [UNIQUE] (Generated UUID)
- `email`: VARCHAR(255) (Recipient Email)
- `template_id`: INT [FK] (Linked to Templates)

### 3. `templates`
Manages customizable certificate layouts.
- `id`: INT [AI, PK]
- `name`: VARCHAR(255)
- `logo_path`: VARCHAR(255)
- `background_image`: VARCHAR(255)
- `content_text`: TEXT

---

## Implementation-related Code

### PDF Generation Logic (`PDFGenerator.java`)
Snippet showing the dynamic rendering of certificates with QR codes and watermarks:

```java
public static byte[] generatePDF(Certificate cert, Template template, String baseUrl, HttpServletRequest request) {
    Document document = new Document(PageSize.A4.rotate());
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try {
        PdfWriter writer = PdfWriter.getInstance(document, out);
        document.open();
        
        // Render Background
        String relativePath = template.getBackgroundImage();
        InputStream is = request.getServletContext().getResourceAsStream(relativePath);
        Image bg = Image.getInstance(is.readAllBytes());
        bg.scaleAbsolute(PageSize.A4.rotate().getWidth(), PageSize.A4.rotate().getHeight());
        bg.setAbsolutePosition(0, 0);
        writer.getDirectContentUnder().addImage(bg);

        // Add Participant Name
        PdfContentByte canvas = writer.getDirectContent();
        ColumnText.showTextAligned(canvas, Element.ALIGN_CENTER, 
            new Phrase(cert.getName(), nameFont), 420, 230, 0);

        // Add QR Code for Verification
        String verifyUrl = baseUrl + "/verify?certId=" + cert.getCertificateId();
        byte[] qrBytes = QRCodeGenerator.generateQRCodeImage(verifyUrl, 90, 90);
        Image qrCode = Image.getInstance(qrBytes);
        qrCode.setAbsolutePosition(710, 200);
        document.add(qrCode);

        document.close();
    } catch (Exception e) { e.printStackTrace(); }
    return out.toByteArray();
}
```

### Data Access Object (`CertificateDAO.java`)
Snippet for persisting certificate records:

```java
public boolean addCertificate(Certificate cert) {
    String query = "INSERT INTO certificates (name, course, date, certificate_id, email, template_id) VALUES (?, ?, ?, ?, ?, ?)";
    try (Connection conn = DBConnection.getConnection();
         PreparedStatement pstmt = conn.prepareStatement(query)) {
        pstmt.setString(1, cert.getName());
        pstmt.setString(2, cert.getCourse());
        pstmt.setDate(3, new java.sql.Date(cert.getDate().getTime()));
        pstmt.setString(4, cert.getCertificateId());
        pstmt.setString(5, cert.getEmail());
        pstmt.setInt(6, cert.getTemplateId());
        return pstmt.executeUpdate() > 0;
    } catch (SQLException e) { e.printStackTrace(); }
    return false;
}
```

---

## Conclusion
The Digital Certificate Generator successfully automates the end-to-end lifecycle of digital credentials. By integrating robust backend logic with a secure verification system, it provides a reliable tool for any organization. Future enhancements could include blockchain-based verification for immutable records, multi-language support, and a drag-and-drop template builder for non-technical users.
