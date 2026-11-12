package com.certgen.dao;

import com.certgen.model.Certificate;
import com.certgen.util.DBConnection;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class CertificateDAO {

    public boolean addCertificate(Certificate cert) {
        String query = "INSERT INTO certificates (name, course, date, certificate_id, email, template_id) VALUES (?, ?, ?, ?, ?, ?)";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(query)) {

            pstmt.setString(1, cert.getName());
            pstmt.setString(2, cert.getCourse());
            pstmt.setDate(3, new java.sql.Date(cert.getDate().getTime()));
            pstmt.setString(4, cert.getCertificateId());
            pstmt.setString(5, cert.getEmail());
            pstmt.setInt(6, cert.getTemplateId() > 0 ? cert.getTemplateId() : 1);

            int rowsAffected = pstmt.executeUpdate();
            return rowsAffected > 0;

        } catch (SQLException e) {
            e.printStackTrace();
        }
        return false;
    }

    public Certificate getCertificateById(String certificateId) {
        String query = "SELECT * FROM certificates WHERE certificate_id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(query)) {

            pstmt.setString(1, certificateId);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    Certificate cert = new Certificate();
                    cert.setId(rs.getInt("id"));
                    cert.setName(rs.getString("name"));
                    cert.setCourse(rs.getString("course"));
                    cert.setDate(rs.getDate("date"));
                    cert.setCertificateId(rs.getString("certificate_id"));
                    cert.setEmail(rs.getString("email"));
                    cert.setTemplateId(rs.getInt("template_id"));
                    return cert;
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return null;
    }

    public List<Certificate> getAllCertificates() {
        List<Certificate> list = new ArrayList<>();
        String query = "SELECT * FROM certificates ORDER BY id DESC";

        try (Connection conn = DBConnection.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(query)) {

            while (rs.next()) {
                Certificate cert = new Certificate();
                cert.setId(rs.getInt("id"));
                cert.setName(rs.getString("name"));
                cert.setCourse(rs.getString("course"));
                cert.setDate(rs.getDate("date"));
                cert.setCertificateId(rs.getString("certificate_id"));
                cert.setEmail(rs.getString("email"));
                cert.setTemplateId(rs.getInt("template_id"));
                list.add(cert);
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return list;
    }
}
