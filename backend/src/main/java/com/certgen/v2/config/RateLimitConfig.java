package com.certgen.v2.config;

import com.certgen.v2.security.AtomicRateLimitRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

@Configuration
public class RateLimitConfig {

    @Bean("verificationRateLimitRegistry")
    public AtomicRateLimitRegistry verificationRateLimitRegistry(
            @Value("${app.rate-limit.verification.capacity:30}") int capacity,
            @Value("${app.rate-limit.verification.max-entries:20000}") int maxEntries
    ) {
        return new AtomicRateLimitRegistry(
                capacity,
                Duration.ofMinutes(1),
                maxEntries,
                Duration.ofMinutes(15)
        );
    }

    @Bean("adminLoginRateLimitRegistry")
    public AtomicRateLimitRegistry adminLoginRateLimitRegistry(
            @Value("${app.rate-limit.admin-login.capacity:10}") int capacity,
            @Value("${app.rate-limit.admin-login.max-entries:5000}") int maxEntries
    ) {
        return new AtomicRateLimitRegistry(
                capacity,
                Duration.ofMinutes(1),
                maxEntries,
                Duration.ofMinutes(15)
        );
    }
}
