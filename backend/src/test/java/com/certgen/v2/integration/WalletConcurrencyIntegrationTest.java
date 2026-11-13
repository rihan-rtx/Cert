package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import com.certgen.v2.security.TenantContextHolder;
import com.certgen.v2.service.WalletService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Test Suite 1: Concurrent Wallet Reservation & Settlement")
public class WalletConcurrencyIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private WalletService walletService;

    @Test
    @DisplayName("Should permit exactly one concurrent batch when combined credit demand exceeds balance")
    void testConcurrentBatchCreditReservation() throws Exception {
        UUID orgId = createTestOrganization("Wallet Org", "wallet-org-" + UUID.randomUUID());
        initializeWallet(orgId, new BigDecimal("1000.00"), BigDecimal.ZERO);

        UUID batchA = UUID.randomUUID();
        UUID batchB = UUID.randomUUID();
        BigDecimal creditsA = new BigDecimal("600.00");
        BigDecimal creditsB = new BigDecimal("500.00");

        int threadCount = 2;
        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch endGate = new CountDownLatch(threadCount);

        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger rejectedCount = new AtomicInteger(0);

        // Task for Batch A
        executor.submit(() -> {
            try {
                TenantContextHolder.setTenantId(orgId);
                startGate.await();
                walletService.reserveCredits(orgId, creditsA, batchA);
                successCount.incrementAndGet();
            } catch (WalletService.InsufficientFundsException e) {
                rejectedCount.incrementAndGet();
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                TenantContextHolder.clear();
                endGate.countDown();
            }
        });

        // Task for Batch B
        executor.submit(() -> {
            try {
                TenantContextHolder.setTenantId(orgId);
                startGate.await();
                walletService.reserveCredits(orgId, creditsB, batchB);
                successCount.incrementAndGet();
            } catch (WalletService.InsufficientFundsException e) {
                rejectedCount.incrementAndGet();
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                TenantContextHolder.clear();
                endGate.countDown();
            }
        });

        startGate.countDown();
        assertTrue(endGate.await(10, TimeUnit.SECONDS), "Threads did not complete in time");
        executor.shutdown();

        assertEquals(1, successCount.get(), "Exactly one batch should acquire the lock and succeed");
        assertEquals(1, rejectedCount.get(), "The competing batch must be rejected due to insufficient funds");

        // Verify database state: Available + Reserved must equal 1000.00
        BigDecimal available = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        BigDecimal reserved = adminJdbcTemplate.queryForObject(
                "SELECT reserved_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );

        assertNotNull(available);
        assertNotNull(reserved);
        assertEquals(new BigDecimal("1000.00"), available.add(reserved));
        assertTrue(available.compareTo(BigDecimal.ZERO) >= 0, "Available balance must never drop below 0");

        // Test settlement: Settle the winning batch (e.g. 500 charged, remaining refunded if any)
        UUID winningBatch = (available.compareTo(new BigDecimal("400.00")) == 0) ? batchA : batchB;
        BigDecimal winningReserved = (winningBatch == batchA) ? creditsA : creditsB;

        BigDecimal charged = winningReserved.subtract(new BigDecimal("50.00"));
        BigDecimal refunded = new BigDecimal("50.00");

        TenantContextHolder.setTenantId(orgId);
        try {
            walletService.settleCredits(orgId, charged, refunded, winningBatch);
        } finally {
            TenantContextHolder.clear();
        }

        BigDecimal finalAvailable = adminJdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );
        BigDecimal finalReserved = adminJdbcTemplate.queryForObject(
                "SELECT reserved_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                orgId
        );

        assertNotNull(finalAvailable);
        assertNotNull(finalReserved);
        assertEquals(new BigDecimal("0.00"), finalReserved, "Reserved balance must be zero after full settlement");
        assertEquals(new BigDecimal("1000.00").subtract(charged), finalAvailable);
    }
}
