package com.certgen.v2.security;

import com.certgen.v2.service.PlatformAdminAuthService;
import io.jsonwebtoken.Claims;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Lazy;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.UUID;

@Component
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtTokenService jwtTokenService;
    private final PlatformAdminAuthService platformAdminAuthService;

    public JwtAuthenticationFilter(JwtTokenService jwtTokenService, @Lazy PlatformAdminAuthService platformAdminAuthService) {
        this.jwtTokenService = jwtTokenService;
        this.platformAdminAuthService = platformAdminAuthService;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain
    ) throws ServletException, IOException {
        String token = resolveToken(request);

        if (StringUtils.hasText(token)) {
            try {
                Claims claims = jwtTokenService.validateAndExtractClaims(token);
                String userId = claims.getSubject();
                String role = claims.get("role", String.class);
                String orgIdStr = claims.get("organizationId", String.class);
                Boolean mfaVerified = claims.get("mfa_verified", Boolean.class);
                Integer tokenVersion = claims.get("token_version", Integer.class);

                if (role != null) {
                    if ("SUPER_ADMIN".equalsIgnoreCase(role) || "PRE_AUTH_SUPER_ADMIN".equalsIgnoreCase(role)) {
                        // Validate token version against database
                        UUID adminId = UUID.fromString(userId);
                        Integer activeVersion = platformAdminAuthService.getActiveTokenVersion(adminId);
                        if (activeVersion == null || activeVersion == -1 || tokenVersion == null || !tokenVersion.equals(activeVersion)) {
                            SecurityContextHolder.clearContext();
                            TenantContextHolder.clear();
                            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                            response.setContentType("application/json");
                            response.getWriter().write("{\"error\":\"Token revoked or version expired\"}");
                            return;
                        }

                        if (Boolean.TRUE.equals(mfaVerified)) {
                            SimpleGrantedAuthority authority = new SimpleGrantedAuthority("ROLE_SUPER_ADMIN");
                            UsernamePasswordAuthenticationToken authentication =
                                    new UsernamePasswordAuthenticationToken(userId, null, Collections.singletonList(authority));
                            SecurityContextHolder.getContext().setAuthentication(authentication);
                            TenantContextHolder.setSuperAdmin(true);
                        } else {
                            // Pre-auth super-admin token (unverified MFA)
                            SimpleGrantedAuthority authority = new SimpleGrantedAuthority("ROLE_PRE_AUTH_SUPER_ADMIN");
                            UsernamePasswordAuthenticationToken authentication =
                                    new UsernamePasswordAuthenticationToken(userId, null, Collections.singletonList(authority));
                            SecurityContextHolder.getContext().setAuthentication(authentication);
                            TenantContextHolder.setSuperAdmin(false);
                        }
                    } else if (orgIdStr != null) {
                        SimpleGrantedAuthority authority = new SimpleGrantedAuthority("ROLE_" + role);
                        UsernamePasswordAuthenticationToken authentication =
                                    new UsernamePasswordAuthenticationToken(userId, null, Collections.singletonList(authority));
                        SecurityContextHolder.getContext().setAuthentication(authentication);
                        TenantContextHolder.setTenantId(UUID.fromString(orgIdStr));
                        TenantContextHolder.setSuperAdmin(false);
                    }
                }
            } catch (Exception e) {
                SecurityContextHolder.clearContext();
                TenantContextHolder.clear();
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.setContentType("application/json");
                response.getWriter().write("{\"error\":\"Invalid or expired JWT token\"}");
                return;
            }
        }

        try {
            filterChain.doFilter(request, response);
        } finally {
            TenantContextHolder.clear();
        }
    }

    private String resolveToken(HttpServletRequest request) {
        String bearerToken = request.getHeader("Authorization");
        if (StringUtils.hasText(bearerToken) && bearerToken.startsWith("Bearer ")) {
            return bearerToken.substring(7);
        }
        return null;
    }
}
