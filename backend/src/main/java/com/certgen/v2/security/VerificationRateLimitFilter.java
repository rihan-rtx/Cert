package com.certgen.v2.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Bucket4j Rate Limiting Filter for Public Verification Endpoints (M6.3 & M6.5).
 * Enforces a strict ceiling of 30 requests per minute per client IP across all public verification paths.
 * Backed by AtomicRateLimitRegistry with bounded memory capacity (20,000 entries).
 */
@Component
public class VerificationRateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(VerificationRateLimitFilter.class);

    private final AtomicRateLimitRegistry rateLimitRegistry;
    private final TrustedProxyValidator trustedProxyValidator;

    public VerificationRateLimitFilter(
            @Qualifier("verificationRateLimitRegistry") AtomicRateLimitRegistry rateLimitRegistry,
            TrustedProxyValidator trustedProxyValidator
    ) {
        this.rateLimitRegistry = rateLimitRegistry;
        this.trustedProxyValidator = trustedProxyValidator;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }

        return !isVerificationEndpoint(path);
    }

    private boolean isVerificationEndpoint(String path) {
        return path.equals("/verify") ||
                path.startsWith("/verify/") ||
                path.startsWith("/api/v1/verify/") ||
                path.startsWith("/api/certificates/verify");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {

        String clientIp;
        try {
            clientIp = trustedProxyValidator.resolveClientIp(request);
        } catch (TrustedProxyValidator.MalformedForwardedHeaderException e) {
            log.warn("Rejected request with malformed forwarded header: {}", e.getMessage());
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"error\":\"Bad Request\",\"message\":\"" + e.getMessage() + "\"}");
            return;
        }

        AtomicRateLimitRegistry.RateLimitResult result = rateLimitRegistry.tryConsume(clientIp);

        if (result == AtomicRateLimitRegistry.RateLimitResult.ALLOWED) {
            filterChain.doFilter(request, response);
        } else {
            log.warn("Verification rate limit triggered for client IP {}: {}", clientIp, result);
            handleRateLimitExceeded(request, response);
        }
    }

    public String resolveClientIp(HttpServletRequest request) {
        return trustedProxyValidator.resolveClientIp(request);
    }

    private void handleRateLimitExceeded(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setStatus(429); // HTTP 429 Too Many Requests
        response.setHeader(HttpHeaders.RETRY_AFTER, "60");

        String accept = request.getHeader(HttpHeaders.ACCEPT);
        if (accept != null && accept.contains(MediaType.TEXT_HTML_VALUE)) {
            response.setContentType(MediaType.TEXT_HTML_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("""
                <!DOCTYPE html>
                <html lang="en">
                <head>
                    <meta charset="UTF-8">
                    <meta name="viewport" content="width=device-width, initial-scale=1.0">
                    <title>429 Too Many Requests | Verification Limit Exceeded</title>
                    <style>
                        body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: #0f172a; color: #f8fafc; display: flex; align-items: center; justify-content: center; min-height: 100vh; margin: 0; padding: 20px; }
                        .card { background: #1e293b; border: 1px solid #334155; border-radius: 16px; padding: 40px; max-width: 480px; text-align: center; box-shadow: 0 25px 50px -12px rgba(0,0,0,0.5); }
                        .badge { display: inline-block; padding: 6px 14px; background: #dc2626; color: white; border-radius: 9999px; font-size: 13px; font-weight: 700; margin-bottom: 20px; }
                        h1 { font-size: 24px; margin: 0 0 12px; color: #f1f5f9; }
                        p { font-size: 14px; color: #94a3b8; line-height: 1.6; margin: 0 0 24px; }
                    </style>
                </head>
                <body>
                    <div class="card">
                        <div class="badge">HTTP 429</div>
                        <h1>Rate Limit Exceeded</h1>
                        <p>You have exceeded the maximum limit of 30 verification requests per minute. Please wait 60 seconds before retrying.</p>
                    </div>
                </body>
                </html>
                """);
        } else {
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("{\"error\":\"Too Many Requests\",\"message\":\"Rate limit exceeded. Maximum 30 requests per minute allowed.\"}");
        }
    }

    public void reset() {
        rateLimitRegistry.reset();
    }

    public int getCachedBucketCount() {
        return rateLimitRegistry.getCachedBucketCount();
    }
}
