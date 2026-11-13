package com.certgen.v2.service;

import com.certgen.v2.security.TenantContextService;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

@Service
public class WalletService {

    private final JdbcTemplate jdbcTemplate;
    private final TenantContextService tenantContextService;

    public WalletService(JdbcTemplate jdbcTemplate, TenantContextService tenantContextService) {
        this.jdbcTemplate = jdbcTemplate;
        this.tenantContextService = tenantContextService;
    }

    public static class InsufficientFundsException extends RuntimeException {
        public InsufficientFundsException(String message) {
            super(message);
        }
    }

    /**
     * Stage 1: Reserves credits for a batch with row-level locking (SELECT ... FOR UPDATE).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void reserveCredits(UUID organizationId, BigDecimal credits, UUID batchId) {
        tenantContextService.applyTenantContext(organizationId);
        // Row-level lock on the organization wallet
        String selectSql = "SELECT id, available_balance, reserved_balance FROM wallets WHERE organization_id = ? FOR UPDATE";
        Map<String, Object> wallet = jdbcTemplate.queryForMap(selectSql, organizationId);

        UUID walletId = (UUID) wallet.get("id");
        BigDecimal available = (BigDecimal) wallet.get("available_balance");
        BigDecimal reserved = (BigDecimal) wallet.get("reserved_balance");

        if (available.compareTo(credits) < 0) {
            throw new InsufficientFundsException(
                    "Insufficient credits available: available=" + available + ", required=" + credits);
        }

        BigDecimal newAvailable = available.subtract(credits);
        BigDecimal newReserved = reserved.add(credits);

        String updateSql = "UPDATE wallets SET available_balance = ?, reserved_balance = ?, updated_at = NOW() WHERE id = ?";
        jdbcTemplate.update(updateSql, newAvailable, newReserved, walletId);

        // Record transaction ledger entry
        String txnSql = "INSERT INTO wallet_transactions " +
                "(organization_id, wallet_id, idempotency_key, amount, type, reference_type, reference_id, balance_after) " +
                "VALUES (?, ?, ?, ?, 'HOLD', 'BATCH_JOB', ?, ?)";
        String idempotencyKey = "BATCH_HOLD:" + batchId;
        jdbcTemplate.update(txnSql, organizationId, walletId, idempotencyKey, credits.negate(), batchId.toString(), newAvailable);
    }

    /**
     * Stage 2: Settles reserved credits (charges actual successes, refunds unspent credits).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void settleCredits(UUID organizationId, BigDecimal creditsToCharge, BigDecimal creditsToRefund, UUID batchId) {
        tenantContextService.applyTenantContext(organizationId);
        String selectSql = "SELECT id, available_balance, reserved_balance FROM wallets WHERE organization_id = ? FOR UPDATE";
        Map<String, Object> wallet = jdbcTemplate.queryForMap(selectSql, organizationId);

        UUID walletId = (UUID) wallet.get("id");
        BigDecimal available = (BigDecimal) wallet.get("available_balance");
        BigDecimal reserved = (BigDecimal) wallet.get("reserved_balance");

        BigDecimal totalSettled = creditsToCharge.add(creditsToRefund);
        if (reserved.compareTo(totalSettled) < 0) {
            throw new IllegalStateException("Cannot settle more than reserved balance: reserved=" + reserved + ", total=" + totalSettled);
        }

        BigDecimal newAvailable = available.add(creditsToRefund);
        BigDecimal newReserved = reserved.subtract(totalSettled);

        String updateSql = "UPDATE wallets SET available_balance = ?, reserved_balance = ?, updated_at = NOW() WHERE id = ?";
        jdbcTemplate.update(updateSql, newAvailable, newReserved, walletId);

        // Record charge entry if > 0
        if (creditsToCharge.compareTo(BigDecimal.ZERO) > 0) {
            String chargeSql = "INSERT INTO wallet_transactions " +
                    "(organization_id, wallet_id, idempotency_key, amount, type, reference_type, reference_id, balance_after) " +
                    "VALUES (?, ?, ?, ?, 'CHARGE', 'BATCH_JOB', ?, ?)";
            jdbcTemplate.update(chargeSql, organizationId, walletId, "BATCH_CHARGE:" + batchId, creditsToCharge.negate(), batchId.toString(), newAvailable);
        }

        // Record refund entry if > 0
        if (creditsToRefund.compareTo(BigDecimal.ZERO) > 0) {
            String refundSql = "INSERT INTO wallet_transactions " +
                    "(organization_id, wallet_id, idempotency_key, amount, type, reference_type, reference_id, balance_after) " +
                    "VALUES (?, ?, ?, ?, 'REFUND', 'BATCH_JOB', ?, ?)";
            jdbcTemplate.update(refundSql, organizationId, walletId, "BATCH_REFUND:" + batchId, creditsToRefund, batchId.toString(), newAvailable);
        }
    }

    @Transactional(readOnly = true)
    public BigDecimal getAvailableBalance(UUID organizationId) {
        tenantContextService.applyTenantContext(organizationId);
        return jdbcTemplate.queryForObject(
                "SELECT available_balance FROM wallets WHERE organization_id = ?",
                BigDecimal.class,
                organizationId
        );
    }
}
