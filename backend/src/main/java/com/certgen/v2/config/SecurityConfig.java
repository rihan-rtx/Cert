package com.certgen.v2.config;

import com.certgen.v2.security.JwtAuthenticationFilter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final JwtAuthenticationFilter jwtAuthenticationFilter;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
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
                        })
                )
                .authorizeHttpRequests(auth -> auth
                        // Public Endpoints
                        .requestMatchers(
                                "/api/v1/auth/**",
                                "/verify/**",
                                "/api/v1/verify/**",
                                "/api/certificates/verify/**",
                                "/api/webhooks/razorpay/**",
                                "/api/webhooks/sns/**",
                                "/uploads/templates/**",
                                "/actuator/health",
                                "/actuator/info"
                        ).permitAll()

                        // Platform Super Admin RBAC (Strictly platform_admins)
                        .requestMatchers("/api/superadmin/**").hasRole("SUPER_ADMIN")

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
                        .anyRequest().authenticated()
                )
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }
}
