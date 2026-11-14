package com.certgen.v2.service.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;

import java.io.IOException;
import java.net.URI;
import java.util.UUID;

/**
 * Production Cloudflare R2 Object Storage Adapter.
 * Leverages AWS S3 SDK v2 to interface with Cloudflare R2's zero-egress S3-compatible API.
 * Active when app.storage.type=r2.
 */
@Service
@ConditionalOnProperty(name = "app.storage.type", havingValue = "r2")
public class R2StorageService implements StorageService {

    private static final Logger log = LoggerFactory.getLogger(R2StorageService.class);

    private final S3Client s3Client;
    private final String bucketName;
    private final String publicBaseUrl;

    public R2StorageService(
            @Value("${app.storage.r2.endpoint:}") String endpoint,
            @Value("${app.storage.r2.access-key:}") String accessKey,
            @Value("${app.storage.r2.secret-key:}") String secretKey,
            @Value("${app.storage.r2.bucket:certgen-templates}") String bucketName,
            @Value("${app.storage.r2.public-base-url:https://cdn.certgen.io}") String publicBaseUrl
    ) {
        this.bucketName = bucketName;
        this.publicBaseUrl = publicBaseUrl.endsWith("/") ? publicBaseUrl.substring(0, publicBaseUrl.length() - 1) : publicBaseUrl;

        if (endpoint != null && !endpoint.isBlank() && accessKey != null && !accessKey.isBlank()) {
            this.s3Client = S3Client.builder()
                    .endpointOverride(URI.create(endpoint))
                    .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)))
                    .region(Region.of("auto"))
                    .build();
            log.info("Initialized Cloudflare R2 Storage Adapter for bucket: {}", bucketName);
        } else {
            this.s3Client = null;
            log.warn("Cloudflare R2 properties incomplete. R2 adapter initialized in stub mode.");
        }
    }

    @Override
    public String storeTemplateAsset(String originalFilename, byte[] content, String contentType) throws IOException {
        String extension = "";
        if (originalFilename != null && originalFilename.contains(".")) {
            extension = originalFilename.substring(originalFilename.lastIndexOf('.'));
        }

        String key = "templates/" + UUID.randomUUID() + extension;

        if (s3Client != null) {
            try {
                PutObjectRequest putReq = PutObjectRequest.builder()
                        .bucket(bucketName)
                        .key(key)
                        .contentType(contentType)
                        .build();

                s3Client.putObject(putReq, RequestBody.fromBytes(content));
                log.info("Uploaded template asset to R2: {}/{}", bucketName, key);
            } catch (Exception e) {
                log.error("Failed to upload asset to R2: {}", e.getMessage(), e);
                throw new IOException("Failed to upload asset to Cloudflare R2: " + e.getMessage(), e);
            }
        }

        return publicBaseUrl + "/" + key;
    }

    @Override
    public String storeBatchZipAsset(String filename, java.nio.file.Path localScratchFile) throws IOException {
        String key = "temp-zips/" + UUID.randomUUID() + "_" + filename;

        if (s3Client != null) {
            try {
                PutObjectRequest putReq = PutObjectRequest.builder()
                        .bucket(bucketName)
                        .key(key)
                        .contentType("application/zip")
                        .build();

                s3Client.putObject(putReq, RequestBody.fromFile(localScratchFile));
                log.info("Uploaded temporary bulk ZIP to Cloudflare R2: {}/{}", bucketName, key);
            } catch (Exception e) {
                log.error("Failed to upload ZIP to Cloudflare R2: {}", e.getMessage(), e);
                throw new IOException("Failed to upload ZIP to Cloudflare R2: " + e.getMessage(), e);
            }
        }

        return publicBaseUrl + "/" + key;
    }

    @Override
    public byte[] loadAsset(String fileUrl) throws IOException {
        if (s3Client == null) {
            throw new IOException("R2 Client is not configured");
        }

        String key = extractKey(fileUrl);
        try {
            GetObjectRequest getReq = GetObjectRequest.builder()
                    .bucket(bucketName)
                    .key(key)
                    .build();

            ResponseBytes<GetObjectResponse> response = s3Client.getObjectAsBytes(getReq);
            return response.asByteArray();
        } catch (Exception e) {
            throw new IOException("Failed to read asset from Cloudflare R2: " + e.getMessage(), e);
        }
    }

    @Override
    public void deleteAsset(String fileUrl) throws IOException {
        if (s3Client == null) return;
        String key = extractKey(fileUrl);
        try {
            DeleteObjectRequest delReq = DeleteObjectRequest.builder()
                    .bucket(bucketName)
                    .key(key)
                    .build();
            s3Client.deleteObject(delReq);
        } catch (Exception e) {
            log.warn("Failed to delete asset from R2: {}", e.getMessage());
        }
    }

    private String extractKey(String fileUrl) {
        if (fileUrl.startsWith(publicBaseUrl)) {
            String sub = fileUrl.substring(publicBaseUrl.length());
            return sub.startsWith("/") ? sub.substring(1) : sub;
        }
        if (fileUrl.startsWith("/")) {
            return fileUrl.substring(1);
        }
        return fileUrl;
    }
}

