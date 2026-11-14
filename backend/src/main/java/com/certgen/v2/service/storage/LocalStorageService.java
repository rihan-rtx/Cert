package com.certgen.v2.service.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

@Service
@ConditionalOnProperty(name = "app.storage.type", havingValue = "local", matchIfMissing = true)
public class LocalStorageService implements StorageService {

    private static final Logger log = LoggerFactory.getLogger(LocalStorageService.class);
    private final Path storageDirectory;
    private final Path tempZipDirectory;

    public LocalStorageService(@Value("${app.storage.local-dir:./uploads/templates}") String storagePath) {
        this.storageDirectory = Paths.get(storagePath).toAbsolutePath().normalize();
        this.tempZipDirectory = this.storageDirectory.getParent().resolve("temp-zips").normalize();
        try {
            Files.createDirectories(this.storageDirectory);
            Files.createDirectories(this.tempZipDirectory);
            log.info("Initialized template storage directory at: {}", this.storageDirectory);
        } catch (IOException e) {
            log.error("Failed to create storage directory {}: {}", this.storageDirectory, e.getMessage());
            throw new IllegalStateException("Failed to initialize storage directory", e);
        }
    }

    @Override
    public String storeTemplateAsset(String originalFilename, byte[] content, String contentType) throws IOException {
        String extension = "";
        if (originalFilename != null && originalFilename.contains(".")) {
            extension = originalFilename.substring(originalFilename.lastIndexOf('.'));
        } else if ("application/pdf".equalsIgnoreCase(contentType)) {
            extension = ".pdf";
        } else if ("image/png".equalsIgnoreCase(contentType)) {
            extension = ".png";
        } else if ("image/jpeg".equalsIgnoreCase(contentType)) {
            extension = ".jpg";
        }

        String uniqueFilename = UUID.randomUUID() + extension;
        Path targetPath = this.storageDirectory.resolve(uniqueFilename).normalize();

        Files.write(targetPath, content, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        log.info("Stored template asset ({} bytes) at {}", content.length, targetPath);

        return "/uploads/templates/" + uniqueFilename;
    }

    @Override
    public String storeBatchZipAsset(String filename, Path localScratchFile) throws IOException {
        Files.createDirectories(this.tempZipDirectory);
        String uniqueFilename = UUID.randomUUID() + "_" + filename;
        Path targetPath = this.tempZipDirectory.resolve(uniqueFilename).normalize();

        Files.copy(localScratchFile, targetPath, StandardCopyOption.REPLACE_EXISTING);
        log.info("Stored temporary batch ZIP at {}", targetPath);

        return "/uploads/temp-zips/" + uniqueFilename;
    }

    @Override
    public byte[] loadAsset(String fileUrl) throws IOException {
        if (fileUrl == null || fileUrl.isBlank()) {
            throw new IllegalArgumentException("File URL cannot be empty");
        }

        Path targetPath = resolvePath(fileUrl);
        if (!Files.exists(targetPath)) {
            throw new IOException("Asset file not found: " + targetPath);
        }

        return Files.readAllBytes(targetPath);
    }

    @Override
    public void deleteAsset(String fileUrl) throws IOException {
        if (fileUrl == null || fileUrl.isBlank()) return;
        Path targetPath = resolvePath(fileUrl);
        Files.deleteIfExists(targetPath);
    }

    private Path resolvePath(String fileUrl) {
        if (fileUrl.startsWith("/uploads/templates/")) {
            return this.storageDirectory.resolve(fileUrl.substring("/uploads/templates/".length())).normalize();
        } else if (fileUrl.startsWith("/uploads/temp-zips/")) {
            return this.tempZipDirectory.resolve(fileUrl.substring("/uploads/temp-zips/".length())).normalize();
        } else if (fileUrl.startsWith("/uploads/")) {
            return this.storageDirectory.getParent().resolve(fileUrl.substring("/uploads/".length())).normalize();
        } else {
            String filename = Paths.get(fileUrl).getFileName().toString();
            return this.storageDirectory.resolve(filename).normalize();
        }
    }
}
