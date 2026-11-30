package com.certgen.util;

import javax.activation.DataHandler;
import javax.activation.DataSource;
import javax.mail.*;
import javax.mail.internet.*;
import javax.mail.util.ByteArrayDataSource;
import java.util.Properties;

public class EmailUtil {

    // Configure your email settings via environment variables
    private static final String SMTP_HOST = "smtp.gmail.com";
    private static final String SMTP_PORT = "587";
    private static final String SENDER_EMAIL = System.getenv("CERTGEN_SENDER_EMAIL");
    private static final String SENDER_PASSWORD = System.getenv("CERTGEN_SENDER_PASSWORD");

    public static boolean sendCertificateEmail(String recipientEmail, String certName, byte[] pdfBytes,
            boolean enableEmail) {
        if (!enableEmail) {
            System.out.println("Email sending is disabled. Skipping email for: " + recipientEmail);
            return false;
        }

        if (SENDER_EMAIL == null || SENDER_EMAIL.trim().isEmpty()
                || SENDER_PASSWORD == null || SENDER_PASSWORD.trim().isEmpty()) {
            System.err.println(
                    "Email credentials not configured (set CERTGEN_SENDER_EMAIL and CERTGEN_SENDER_PASSWORD). Skipping email.");
            return false;
        }

        if (recipientEmail == null || recipientEmail.trim().isEmpty()) {
            System.out.println("No recipient email provided. Skipping email.");
            return false;
        }

        try {
            Properties props = new Properties();
            props.put("mail.smtp.auth", "true");
            props.put("mail.smtp.starttls.enable", "true");
            props.put("mail.smtp.host", SMTP_HOST);
            props.put("mail.smtp.port", SMTP_PORT);

            Session session = Session.getInstance(props, new Authenticator() {
                protected PasswordAuthentication getPasswordAuthentication() {
                    return new PasswordAuthentication(SENDER_EMAIL, SENDER_PASSWORD);
                }
            });

            Message message = new MimeMessage(session);
            message.setFrom(new InternetAddress(SENDER_EMAIL));
            message.setRecipients(Message.RecipientType.TO, InternetAddress.parse(recipientEmail));
            message.setSubject("Your Digital Certificate");

            // Email Body
            MimeBodyPart textPart = new MimeBodyPart();
            textPart.setText("Hello,\n\nPlease find your digital certificate attached.\n\nBest Regards,\nAdmin");

            // PDF Attachment
            MimeBodyPart attachmentPart = new MimeBodyPart();
            DataSource source = new ByteArrayDataSource(pdfBytes, "application/pdf");
            attachmentPart.setDataHandler(new DataHandler(source));
            attachmentPart.setFileName(certName + "_Certificate.pdf");

            Multipart multipart = new MimeMultipart();
            multipart.addBodyPart(textPart);
            multipart.addBodyPart(attachmentPart);

            message.setContent(multipart);

            Transport.send(message);
            System.out.println("Email sent successfully to: " + recipientEmail);
            return true;

        } catch (Exception e) {
            System.err.println("Failed to send email to " + recipientEmail + ". Error: " + e.getMessage());
            e.printStackTrace();
            // We catch the exception and return false so the certificate generation flow
            // does not break.
            return false;
        }
    }
}
