package com.certgen.v2.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Validates trusted reverse proxy ingress and evaluates X-Forwarded-For headers
 * from right to left, preventing client IP spoofing and rejecting malformed headers.
 */
@Component
public class TrustedProxyValidator {

    public static class MalformedForwardedHeaderException extends RuntimeException {
        public MalformedForwardedHeaderException(String message) {
            super(message);
        }
    }

    private static final Pattern IPV4_PATTERN = Pattern.compile(
            "^((25[0-5]|(2[0-4]|1\\d|[1-9]|)\\d)\\.){3}(25[0-5]|(2[0-4]|1\\d|[1-9]|)\\d)$"
    );

    private final List<CidrRange> trustedCidrs;

    public TrustedProxyValidator(
            @Value("${app.security.trusted-proxies:127.0.0.1/32,::1/128}") String trustedProxiesConfig
    ) {
        this.trustedCidrs = parseCidrs(trustedProxiesConfig);
    }

    public String resolveClientIp(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr() != null ? request.getRemoteAddr().trim() : "127.0.0.1";

        // 1. If immediate socket caller is NOT a trusted proxy, ignore all forwarded headers completely
        if (!isTrustedProxy(remoteAddr)) {
            return remoteAddr;
        }

        // 2. Caller IS a trusted proxy: inspect X-Forwarded-For
        String xForwardedFor = request.getHeader("X-Forwarded-For");
        if (xForwardedFor == null) {
            // Optional fallback to X-Real-IP if present
            String xRealIp = request.getHeader("X-Real-IP");
            if (xRealIp != null && !xRealIp.isBlank()) {
                String trimmedReal = xRealIp.trim();
                if (!isValidIp(trimmedReal)) {
                    throw new MalformedForwardedHeaderException("Malformed X-Real-IP header");
                }
                return trimmedReal;
            }
            return remoteAddr;
        }

        if (xForwardedFor.isBlank()) {
            throw new MalformedForwardedHeaderException("Blank X-Forwarded-For header received from trusted proxy");
        }

        String[] tokens = xForwardedFor.split(",");
        if (tokens.length == 0) {
            throw new MalformedForwardedHeaderException("Empty X-Forwarded-For header tokens");
        }

        // 3. Right-to-Left Traversal
        for (int i = tokens.length - 1; i >= 0; i--) {
            String token = tokens[i].trim();
            if (token.isEmpty() || !isValidIp(token)) {
                throw new MalformedForwardedHeaderException("Malformed X-Forwarded-For header: invalid IP token '" + token + "'");
            }

            if (!isTrustedProxy(token)) {
                // First untrusted upstream IP is the genuine client IP
                return token;
            }
        }

        // If all hops were trusted proxies, return leftmost valid hop
        return tokens[0].trim();
    }

    public boolean isTrustedProxy(String ip) {
        if (ip == null || ip.isBlank()) {
            return false;
        }
        try {
            InetAddress addr = InetAddress.getByName(ip.trim());
            for (CidrRange cidr : trustedCidrs) {
                if (cidr.contains(addr)) {
                    return true;
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    public boolean isValidIp(String ip) {
        if (ip == null || ip.isBlank() || "unknown".equalsIgnoreCase(ip.trim())) {
            return false;
        }
        String clean = ip.trim();
        if (IPV4_PATTERN.matcher(clean).matches()) {
            return true;
        }
        try {
            InetAddress addr = InetAddress.getByName(clean);
            return addr.getHostAddress().equalsIgnoreCase(clean) || clean.contains(":");
        } catch (Exception e) {
            return false;
        }
    }

    private List<CidrRange> parseCidrs(String config) {
        List<CidrRange> list = new ArrayList<>();
        if (config == null || config.isBlank()) {
            return list;
        }
        for (String part : config.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                try {
                    list.add(new CidrRange(trimmed));
                } catch (Exception ignored) {}
            }
        }
        return list;
    }

    private static class CidrRange {
        private final InetAddress networkAddress;
        private final int prefixLength;

        public CidrRange(String cidr) throws Exception {
            if (cidr.contains("/")) {
                String[] parts = cidr.split("/");
                this.networkAddress = InetAddress.getByName(parts[0]);
                this.prefixLength = Integer.parseInt(parts[1]);
            } else {
                this.networkAddress = InetAddress.getByName(cidr);
                this.prefixLength = this.networkAddress.getAddress().length * 8;
            }
        }

        public boolean contains(InetAddress address) {
            byte[] targetBytes = address.getAddress();
            byte[] networkBytes = networkAddress.getAddress();
            if (targetBytes.length != networkBytes.length) {
                return false;
            }

            int bitsToCheck = prefixLength;
            for (int i = 0; i < targetBytes.length; i++) {
                if (bitsToCheck >= 8) {
                    if (targetBytes[i] != networkBytes[i]) return false;
                    bitsToCheck -= 8;
                } else if (bitsToCheck > 0) {
                    int mask = ~((1 << (8 - bitsToCheck)) - 1);
                    if ((targetBytes[i] & mask) != (networkBytes[i] & mask)) return false;
                    bitsToCheck = 0;
                } else {
                    break;
                }
            }
            return true;
        }
    }
}
