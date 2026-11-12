package com.certgen.dao;

import com.certgen.model.Template;
import com.certgen.util.DBConnection;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class TemplateDAO {

    public Template getTemplateById(int id) {
        String query = "SELECT * FROM templates WHERE id = ?";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(query)) {

            pstmt.setInt(1, id);
            try (ResultSet rs = pstmt.executeQuery()) {
                if (rs.next()) {
                    return new Template(
                        rs.getInt("id"),
                        rs.getString("name"),
                        rs.getString("logo_path"),
                        rs.getString("background_image"),
                        rs.getString("content_text")
                    );
                }
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return null;
    }

    public List<Template> getAllTemplates() {
        List<Template> list = new ArrayList<>();
        String query = "SELECT * FROM templates ORDER BY id ASC";

        try (Connection conn = DBConnection.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery(query)) {

            while (rs.next()) {
                list.add(new Template(
                    rs.getInt("id"),
                    rs.getString("name"),
                    rs.getString("logo_path"),
                    rs.getString("background_image"),
                    rs.getString("content_text")
                ));
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return list;
    }

    public boolean addTemplate(Template template) {
        String query = "INSERT INTO templates (name, logo_path, background_image, content_text) VALUES (?, ?, ?, ?)";
        try (Connection conn = DBConnection.getConnection();
             PreparedStatement pstmt = conn.prepareStatement(query)) {

            pstmt.setString(1, template.getName());
            pstmt.setString(2, template.getLogoPath());
            pstmt.setString(3, template.getBackgroundImage());
            pstmt.setString(4, template.getContentText());

            return pstmt.executeUpdate() > 0;
        } catch (SQLException e) {
            e.printStackTrace();
        }
        return false;
    }
}
