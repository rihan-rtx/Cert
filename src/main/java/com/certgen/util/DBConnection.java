package com.certgen.util;

import java.sql.Connection;
import java.sql.DriverManager;

public class DBConnection {

    private static final String URL = "jdbc:mysql://127.0.0.1:3306/cert_gen?useSSL=false&serverTimezone=UTC";
    private static final String USER = "root";
    private static final String PASSWORD = "root";

    public static Connection getConnection() {
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");

            System.out.println("👉 Trying DB connection...");

            Connection conn = DriverManager.getConnection(URL, USER, PASSWORD);

            System.out.println("✅ DB Connected Successfully!");
            return conn;

        } catch (Exception e) {
            System.out.println("❌ DB Connection Failed!");
            e.printStackTrace(); // THIS will show real error
            return null;
        }
    }
}