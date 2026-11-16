package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.security.AtomicRateLimitRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("Milestone 6.5: Atomic Rate Limit Registry Concurrency & Memory Safety Tests")
public class RateLimitRegistryIntegrationTest extends BaseIntegrationTest {

    @Autowired
    @Qualifier("verificationRateLimitRegistry")
    private AtomicRateLimitRegistry verificationRegistry;

    @Autowired
    @Qualifier("adminLoginRateLimitRegistry")
    private AtomicRateLimitRegistry adminLoginRegistry;

    @Test
    @DisplayName("Capacity Enforcement: Bounded capacity rejects new IP when maxEntries is reached")
    void testAtomicCapacityReservationAndSaturation() {
        // Create custom small registry with maxEntries = 5
        AtomicRateLimitRegistry smallRegistry = new AtomicRateLimitRegistry(
                5, Duration.ofMinutes(1), 5, Duration.ofMinutes(15));

        // Insert 5 distinct IPs
        for (int i = 1; i <= 5; i++) {
            AtomicRateLimitRegistry.RateLimitResult res = smallRegistry.tryConsume("192.0.2." + i);
            assertEquals(AtomicRateLimitRegistry.RateLimitResult.ALLOWED, res);
        }
        assertEquals(5, smallRegistry.getGlobalEntryCount());

        // 6th distinct IP must be rejected with CAPACITY_EXCEEDED (fail-safe memory protection)
        AtomicRateLimitRegistry.RateLimitResult res6 = smallRegistry.tryConsume("192.0.2.6");
        assertEquals(AtomicRateLimitRegistry.RateLimitResult.CAPACITY_EXCEEDED, res6);
        assertEquals(5, smallRegistry.getGlobalEntryCount(), "Capacity reservation must not leak on rejection");
    }

    @Test
    @DisplayName("Leak Prevention: Concurrent threads inserting same IP allocate exactly 1 capacity slot")
    void testLeakPreventionOnConcurrentInsertion() {
        AtomicRateLimitRegistry registry = new AtomicRateLimitRegistry(
                100, Duration.ofMinutes(1), 50, Duration.ofMinutes(15));

        String testIp = "203.0.113.99";
        List<CompletableFuture<Void>> futures = new ArrayList<>();

        for (int i = 0; i < 20; i++) {
            futures.add(CompletableFuture.runAsync(() -> {
                registry.tryConsume(testIp);
            }));
        }

        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();

        assertEquals(1, registry.getGlobalEntryCount(), "Exactly 1 map entry and 1 capacity reservation must exist for identical IP");
    }

    @Test
    @DisplayName("Eviction Safety: Stale idle entries are removed under bin locks and release capacity")
    void testBinLockedStaleEviction() throws InterruptedException {
        // Registry with 100ms idle expiry
        AtomicRateLimitRegistry fastEvictRegistry = new AtomicRateLimitRegistry(
                10, Duration.ofMinutes(1), 10, Duration.ofMillis(100));

        fastEvictRegistry.tryConsume("198.51.100.1");
        fastEvictRegistry.tryConsume("198.51.100.2");
        assertEquals(2, fastEvictRegistry.getGlobalEntryCount());

        // Wait for entries to become stale
        Thread.sleep(150);

        int evicted = fastEvictRegistry.evictStaleEntries();
        assertEquals(2, evicted, "Both idle entries must be evicted");
        assertEquals(0, fastEvictRegistry.getGlobalEntryCount(), "Evicted entries must release capacity");
    }

    @Test
    @DisplayName("Registry Scope Isolation: Verification and Admin registries have independent limits and capacities")
    void testSeparateRegistryPolicies() {
        assertEquals(30, verificationRegistry.getCapacity());
        assertEquals(20000, verificationRegistry.getMaxEntries());

        assertEquals(10, adminLoginRegistry.getCapacity());
        assertEquals(5000, adminLoginRegistry.getMaxEntries());

        String sharedIp = "192.0.2.55";

        // Exhaust admin login registry (10 tokens)
        for (int i = 0; i < 10; i++) {
            assertEquals(AtomicRateLimitRegistry.RateLimitResult.ALLOWED, adminLoginRegistry.tryConsume(sharedIp));
        }
        assertEquals(AtomicRateLimitRegistry.RateLimitResult.RATE_LIMITED, adminLoginRegistry.tryConsume(sharedIp));

        // Verification registry for same IP is completely unaffected!
        assertEquals(AtomicRateLimitRegistry.RateLimitResult.ALLOWED, verificationRegistry.tryConsume(sharedIp));
    }
}
