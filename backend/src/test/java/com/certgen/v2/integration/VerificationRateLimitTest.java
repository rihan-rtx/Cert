package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.security.VerificationRateLimitFilter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@AutoConfigureMockMvc
@DisplayName("Milestone 6.3: Bucket4j Verification Rate Limiting Tests")
public class VerificationRateLimitTest extends BaseIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private VerificationRateLimitFilter rateLimitFilter;

    @BeforeEach
    void resetRateLimiter() {
        rateLimitFilter.reset();
    }

    @Test
    @DisplayName("Rate Limit Ceiling: 30 requests allowed; 31st request triggers HTTP 429")
    void testRateLimitCeilingAndRejection() throws Exception {
        String clientIp = "192.0.2.10";

        // 30 requests should all succeed
        for (int i = 1; i <= 30; i++) {
            mockMvc.perform(get("/verify")
                            .param("certId", "CERT-SAMPLE-" + i)
                            .header("X-Forwarded-For", clientIp)
                            .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                    .andExpect(status().isOk());
        }

        // 31st request should be rejected with HTTP 429 Too Many Requests
        mockMvc.perform(get("/verify")
                        .param("certId", "CERT-SAMPLE-31")
                        .header("X-Forwarded-For", clientIp)
                        .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string(HttpHeaders.RETRY_AFTER, "60"))
                .andExpect(jsonPath("$.error").value("Too Many Requests"))
                .andExpect(jsonPath("$.message").value(containsString("Rate limit exceeded")));
    }

    @Test
    @DisplayName("Client IP Isolation: Throttling IP A does NOT throttle distinct IP B")
    void testClientIpIsolation() throws Exception {
        String ipA = "198.51.100.1";
        String ipB = "198.51.100.2";

        // Exhaust IP A
        for (int i = 0; i < 30; i++) {
            mockMvc.perform(get("/verify")
                            .param("certId", "CERT-A-" + i)
                            .header("X-Forwarded-For", ipA))
                    .andExpect(status().isOk());
        }

        // IP A is now rate-limited
        mockMvc.perform(get("/verify")
                        .param("certId", "CERT-A-EXTRA")
                        .header("X-Forwarded-For", ipA))
                .andExpect(status().isTooManyRequests());

        // IP B should still be allowed immediately
        mockMvc.perform(get("/verify")
                        .param("certId", "CERT-B-FIRST")
                        .header("X-Forwarded-For", ipB))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Proxy Chain Resolution: Extracts originating client IP from multi-hop X-Forwarded-For header")
    void testProxyChainIpResolution() throws Exception {
        // Multi-proxy header: "clientIp, proxy1, proxy2"
        String proxyChain = "203.0.113.88, 10.0.0.1, 172.16.0.1";

        for (int i = 0; i < 30; i++) {
            mockMvc.perform(get("/verify")
                            .param("certId", "CERT-CHAIN-" + i)
                            .header("X-Forwarded-For", proxyChain))
                    .andExpect(status().isOk());
        }

        // 31st request with same client IP in chain is throttled
        mockMvc.perform(get("/verify")
                        .param("certId", "CERT-CHAIN-31")
                        .header("X-Forwarded-For", "203.0.113.88, 10.0.0.2"))
                .andExpect(status().isTooManyRequests());
    }

    @Test
    @DisplayName("Content Negotiation on 429: Returns HTML page when browser requests text/html")
    void testRateLimitHtmlResponse() throws Exception {
        String clientIp = "192.0.2.77";

        for (int i = 0; i < 30; i++) {
            mockMvc.perform(get("/verify")
                            .param("certId", "CERT-HTML-" + i)
                            .header("X-Forwarded-For", clientIp))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(get("/verify")
                        .param("certId", "CERT-HTML-31")
                        .header("X-Forwarded-For", clientIp)
                        .header(HttpHeaders.ACCEPT, MediaType.TEXT_HTML_VALUE))
                .andExpect(status().isTooManyRequests())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andExpect(content().string(containsString("HTTP 429")))
                .andExpect(content().string(containsString("Rate Limit Exceeded")));
    }

    @Test
    @DisplayName("Scope Precision: Non-verification endpoints are NOT throttled by verification rate limiter")
    void testNonVerificationEndpointsBypassRateLimiter() throws Exception {
        String clientIp = "192.0.2.99";

        // Exhaust verification limit
        for (int i = 0; i < 30; i++) {
            mockMvc.perform(get("/verify")
                            .param("certId", "CERT-SCOPE-" + i)
                            .header("X-Forwarded-For", clientIp))
                    .andExpect(status().isOk());
        }

        mockMvc.perform(get("/verify")
                        .param("certId", "CERT-SCOPE-EXCEEDED")
                        .header("X-Forwarded-For", clientIp))
                .andExpect(status().isTooManyRequests());

        // A non-verification endpoint (such as /api/v1/auth/login) should NOT be throttled by this filter
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"invalid@test.com\",\"password\":\"wrong\"}")
                        .header("X-Forwarded-For", clientIp))
                .andExpect(status().isBadRequest()); // Returns 400 Bad Request from AuthController, NOT 429 Too Many Requests!
    }
}
