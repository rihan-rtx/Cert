package com.certgen.v2.service.storage;

import java.io.IOException;

public interface StorageService {
    String storeTemplateAsset(String filename, byte[] content, String contentType) throws IOException;
    byte[] loadAsset(String fileUrl) throws IOException;
    void deleteAsset(String fileUrl) throws IOException;
}

