package com.certgen.v2.service.storage;

import java.io.IOException;
import java.nio.file.Path;

public interface StorageService {
    String storeTemplateAsset(String filename, byte[] content, String contentType) throws IOException;
    String storeBatchZipAsset(String filename, Path localScratchFile) throws IOException;
    byte[] loadAsset(String fileUrl) throws IOException;
    void deleteAsset(String fileUrl) throws IOException;
}
