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
 * IP-level rate limiting filter for Platform Admin authentication endpoints (M6.5).
 * Enforces 10 requests per minute per client IP to prevent network-level brute forcing.
 * Backed by an independent AtomicRateLimitRegistry (5,000 capacity).
 */
@Component
public class SuperAdminLoginRateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(SuperAdminLoginRateLimitFilter.class);

    private final AtomicRateLimitRegistry adminLoginRateLimitRegistry;
    private final TrustedProxyValidator trustedProxyValidator;

    public SuperAdminLoginRateLimitFilter(
            @Qualifier("adminLoginRateLimitRegistry") AtomicRateLimitRegistry adminLoginRateLimitRegistry,
            TrustedProxyValidator trustedProxyValidator
    ) {
        this.adminLoginRateLimitRegistry = adminLoginRateLimitRegistry;
        this.trustedProxyValidator = trustedProxyValidator;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && path.startsWith(contextPath)) {
            path = path.substring(contextPath.length());
        }

        return !path.startsWith("/api/v1/platform-admin/auth/");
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
            log.warn("Rejected platform-admin auth request with malformed header: {}", e.getMessage());
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write("{\"error\":\"Bad Request\",\"message\":\"" + e.getMessage() + "\"}");
            return;
        }

        AtomicRateLimitRegistry.RateLimitResult result = adminLoginRateLimitRegistry.tryConsume(clientIp);

        if (result == AtomicRateLimitRegistry.RateLimitResult.ALLOWED) {
            filterChain.doFilter(request, response);
        } else {
            log.warn("Platform admin login rate limit exceeded for client IP {}: {}", clientIp, result);
            response.setStatus(429);
            response.setHeader(HttpHeaders.RETRY_AFTER, "60");
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write("{\"error\":\"Too Many Requests\",\"message\":\"Too many admin login attempts from this IP. Please wait 60 seconds.\"}");
        }
    }

    public void reset() {
        adminLoginRateLimitRegistry.reset();
    }
}
