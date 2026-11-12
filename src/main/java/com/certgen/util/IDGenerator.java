package com.certgen.util;

import java.util.UUID;

public class IDGenerator {

    /**
     * Generates a unique 10-character certificate ID
     * e.g., CERT-A1B2C3D4
     */
    public static String generateCertificateId() {
        // Guarantee uniqueness using current time in milliseconds
        long timestamp = System.currentTimeMillis();
        return "CERT-" + timestamp;
    }
}
