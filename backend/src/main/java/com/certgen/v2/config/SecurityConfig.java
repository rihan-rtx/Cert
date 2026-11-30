package com.certgen.v2.config;

import com.certgen.v2.security.JwtAuthenticationFilter;
import com.certgen.v2.security.SuperAdminLoginRateLimitFilter;
import com.certgen.v2.security.VerificationRateLimitFilter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final VerificationRateLimitFilter rateLimitFilter;
    private final SuperAdminLoginRateLimitFilter adminLoginRateLimitFilter;

    public SecurityConfig(
            JwtAuthenticationFilter jwtAuthenticationFilter,
            VerificationRateLimitFilter rateLimitFilter,
            SuperAdminLoginRateLimitFilter adminLoginRateLimitFilter) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.rateLimitFilter = rateLimitFilter;
        this.adminLoginRateLimitFilter = adminLoginRateLimitFilter;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .cors(Customizer.withDefaults())
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) -> {
                            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                            response.setContentType("application/json");
                            response.getWriter().write("{\"error\":\"Unauthorized - Authentication required\"}");
                        })
                        .accessDeniedHandler((request, response, accessDeniedException) -> {
                            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                            response.setContentType("application/json");
                            response.getWriter().write("{\"error\":\"Forbidden - Insufficient role permissions\"}");
                        }))
                .authorizeHttpRequests(auth -> auth
                        // Public Endpoints
                        .requestMatchers(
                                "/api/v1/auth/**",
                                "/api/v1/platform-admin/auth/**",
                                "/verify",
                                "/verify/**",
                                "/api/v1/verify/**",
                                "/api/certificates/verify/**",
                                "/api/webhooks/razorpay/**",
                                "/api/webhooks/sns/**",
                                "/uploads/templates/**",
                                "/actuator/health",
                                "/actuator/info")
                        .permitAll()

                        // Actuator Management Security (Super Admin only for management endpoints)
                        .requestMatchers("/actuator/**").hasRole("SUPER_ADMIN")

                        // Platform Super Admin RBAC (Strictly platform_admins with verified MFA)
                        .requestMatchers("/api/superadmin/**").hasRole("SUPER_ADMIN")

                        // Tenant Organization Profile & Settings RBAC
                        .requestMatchers(HttpMethod.GET, "/api/orgs/**").hasAnyRole("ORG_ADMIN", "ISSUER")
                        .requestMatchers(HttpMethod.PUT, "/api/orgs/**").hasRole("ORG_ADMIN")

                        // Template Management RBAC (ORG_ADMIN and ISSUER)
                        .requestMatchers("/api/templates/**").hasAnyRole("ORG_ADMIN", "ISSUER")

                        // Certificate Issuance & Batch Queue RBAC (ORG_ADMIN and ISSUER)
                        .requestMatchers("/api/certificates/**").hasAnyRole("ORG_ADMIN", "ISSUER")
                        .requestMatchers("/api/batches/**").hasAnyRole("ORG_ADMIN", "ISSUER")

                        // Credit Wallet & Billing RBAC
                        .requestMatchers("/api/wallets/**").hasAnyRole("ORG_ADMIN", "ISSUER")
                        .requestMatchers("/api/credit-packages/**").hasAnyRole("ORG_ADMIN", "ISSUER", "SUPER_ADMIN")
                        .requestMatchers("/api/pricing/**").hasAnyRole("ORG_ADMIN", "ISSUER", "SUPER_ADMIN")

                        // Email Outbox & Delivery RBAC
                        .requestMatchers("/api/emails/**").hasAnyRole("ORG_ADMIN", "ISSUER")

                        // Organization Admin RBAC
                        .requestMatchers("/api/v1/admin/**").hasRole("ORG_ADMIN")

                        // Workspace Issuer RBAC (Accessible by both ORG_ADMIN and ISSUER)
                        .requestMatchers("/api/v1/issuer/**").hasAnyRole("ORG_ADMIN", "ISSUER")

                        // Any other request must be authenticated
                        .anyRequest().authenticated())
                .addFilterBefore(adminLoginRateLimitFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(rateLimitFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();

        // 1. Public Verification Policy: Permissive GET for universal verification
        // embedding
        CorsConfiguration publicVerifyCors = new CorsConfiguration();
        publicVerifyCors.setAllowedOriginPatterns(List.of("*"));
        publicVerifyCors.setAllowedMethods(List.of("GET", "OPTIONS"));
        publicVerifyCors
                .setAllowedHeaders(List.of("Accept", "Content-Type", "Origin", "X-Forwarded-For", "User-Agent"));
        publicVerifyCors.setAllowCredentials(false);
        publicVerifyCors.setMaxAge(3600L);

        source.registerCorsConfiguration("/verify", publicVerifyCors);
        source.registerCorsConfiguration("/verify/**", publicVerifyCors);
        source.registerCorsConfiguration("/api/v1/verify/**", publicVerifyCors);
        source.registerCorsConfiguration("/api/certificates/verify/**", publicVerifyCors);

        // 2. Authenticated API Policy: Strict origins with credential support
        CorsConfiguration apiCors = new CorsConfiguration();
        apiCors.setAllowedOriginPatterns(List.of(
                "http://localhost:[*]",
                "http://127.0.0.1:[*]",
                "https://*.certgen.com",
                "https://certgen.com"));
        apiCors.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
        apiCors.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "X-Requested-With", "Origin"));
        apiCors.setAllowCredentials(true);
        apiCors.setMaxAge(3600L);

        source.registerCorsConfiguration("/api/**", apiCors);

        return source;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
