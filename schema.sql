CREATE DATABASE IF NOT EXISTS cert_gen;
USE cert_gen;

CREATE TABLE IF NOT EXISTS admin (
    username VARCHAR(50) PRIMARY KEY,
    password VARCHAR(255) NOT NULL
);

-- Insert a default admin user for initial login
-- NOTE: Password hashing in production is highly recommended. Using plain text for simplicity in this project.
INSERT IGNORE INTO admin (username, password) VALUES ('admin', 'admin123');

CREATE TABLE IF NOT EXISTS certificates (
    id INT AUTO_INCREMENT PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    course VARCHAR(255) NOT NULL,
    date DATE NOT NULL,
    certificate_id VARCHAR(50) UNIQUE NOT NULL
);

-- 1. Create a table for managing multiple customizable templates
CREATE TABLE IF NOT EXISTS templates (
    id INT PRIMARY KEY AUTO_INCREMENT,
    name VARCHAR(255) NOT NULL,
    logo_path VARCHAR(255),          
    background_image VARCHAR(255),
    content_text TEXT               
);

-- 2. Modify existing certificates table to link templates and store user email
ALTER TABLE certificates ADD COLUMN email VARCHAR(255);
ALTER TABLE certificates ADD COLUMN template_id INT;
ALTER TABLE certificates ADD CONSTRAINT fk_template FOREIGN KEY (template_id) REFERENCES templates(id);

-- 3. Insert a default template so existing certificates don't break
INSERT IGNORE INTO templates (id, name, background_image, logo_path, content_text) 
VALUES (1, 'Default Template', NULL, NULL, 'This is proudly presented to');
