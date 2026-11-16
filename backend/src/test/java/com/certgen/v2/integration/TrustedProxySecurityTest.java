package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.security.AtomicRateLimitRegistry;
import com.certgen.v2.security.TrustedProxyValidator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
@DisplayName("Milestone 6.5: Trusted Proxy Validation & Client IP Sanitization Tests")
public class TrustedProxySecurityTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TrustedProxyValidator trustedProxyValidator;

    @Autowired
    @Qualifier("verificationRateLimitRegistry")
    private AtomicRateLimitRegistry verificationRegistry;

    @Test
    @DisplayName("Malformed Forwarded-For: Invalid IP tokens rejected with HTTP 400 Bad Request")
    void testMalformedForwardedForRejectedWithHttp400() throws Exception {
        int initialCacheCount = verificationRegistry.getGlobalEntryCount();

        mockMvc.perform(get("/verify")
                        .param("certId", "SAMPLE-CERT")
                        .header("X-Forwarded-For", "bad-ip-address; DROP TABLE users"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Bad Request"));

        // Cache must not have been contaminated with the invalid token
        assertEquals(initialCacheCount, verificationRegistry.getGlobalEntryCount(),
                "Malformed IP tokens must never become cache keys in RateLimitRegistry");
    }

    @Test
    @DisplayName("Blank Forwarded-For: Whitespace and empty headers rejected with HTTP 400")
    void testBlankForwardedForRejectedWithHttp400() throws Exception {
        mockMvc.perform(get("/verify")
                        .param("certId", "SAMPLE-CERT")
                        .header("X-Forwarded-For", "   "))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/verify")
                        .param("certId", "SAMPLE-CERT")
                        .header("X-Forwarded-For", " , "))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("Right-to-Left Traversal: Correctly discards trusted proxies and selects genuine client IP")
    void testRightToLeftIpExtraction() {
        // Mock request from trusted proxy (127.0.0.1) with chain: genuine_client, trusted_proxy
        org.springframework.mock.web.MockHttpServletRequest request = new org.springframework.mock.web.MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Forwarded-For", "203.0.113.195, 127.0.0.1");

        String clientIp = trustedProxyValidator.resolveClientIp(request);
        assertEquals("203.0.113.195", clientIp, "Right-to-left traversal must skip trusted proxy and pick genuine client IP");
    }

    @Test
    @DisplayName("Untrusted Direct Connection: Ignores forwarded headers completely")
    void testUntrustedSocketIgnoresForwardedFor() {
        org.springframework.mock.web.MockHttpServletRequest request = new org.springframework.mock.web.MockHttpServletRequest();
        // Remote caller is an untrusted external IP
        request.setRemoteAddr("198.51.100.77");
        request.addHeader("X-Forwarded-For", "1.1.1.1"); // Attempted spoof

        String clientIp = trustedProxyValidator.resolveClientIp(request);
        assertEquals("198.51.100.77", clientIp, "Untrusted direct sockets cannot spoof IP via headers");
    }

    @Test
    @DisplayName("Untrusted Internal Client: Private IP not in trusted CIDRs cannot spoof X-Forwarded-For")
    void testUntrustedInternalClientCannotSpoofForwardedFor() {
        // Validator instantiated with default production configuration (loopback only)
        TrustedProxyValidator defaultValidator = new TrustedProxyValidator("127.0.0.1/32,::1/128");
        org.springframework.mock.web.MockHttpServletRequest request = new org.springframework.mock.web.MockHttpServletRequest();

        // Direct socket connection from an internal host in 10.0.0.0/8
        request.setRemoteAddr("10.0.1.55");
        request.addHeader("X-Forwarded-For", "203.0.113.195"); // Spoofed public IP

        String clientIp = defaultValidator.resolveClientIp(request);
        assertEquals("10.0.1.55", clientIp,
                "Untrusted internal host socket IP must be returned; forwarded headers must be ignored");
    }
}
