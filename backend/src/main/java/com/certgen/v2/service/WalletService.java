package com.certgen.v2.service;

import com.certgen.v2.dto.WalletResponseDto;
import com.certgen.v2.dto.WalletTransactionDto;
import com.certgen.v2.security.TenantContextService;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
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
     * Retrieves the wallet for the tenant. Creates one if it does not yet exist.
     */
    @Transactional
    public WalletResponseDto getOrCreateWallet(UUID organizationId) {
        tenantContextService.applyTenantContext(organizationId);
        try {
            return jdbcTemplate.queryForObject(
                    "SELECT id, organization_id, available_balance, reserved_balance, updated_at " +
                    "FROM wallets WHERE organization_id = ?",
                    (rs, rowNum) -> {
                        BigDecimal avail = rs.getBigDecimal("available_balance");
                        BigDecimal res = rs.getBigDecimal("reserved_balance");
                        return new WalletResponseDto(
                                rs.getObject("id", UUID.class),
                                rs.getObject("organization_id", UUID.class),
                                avail,
                                res,
                                avail.add(res),
                                rs.getTimestamp("updated_at").toInstant()
                        );
                    },
                    organizationId
            );
        } catch (EmptyResultDataAccessException e) {
            UUID walletId = UUID.randomUUID();
            jdbcTemplate.update(
                    "INSERT INTO wallets (id, organization_id, available_balance, reserved_balance, updated_at) " +
                    "VALUES (?, ?, 0.00, 0.00, NOW()) ON CONFLICT (organization_id) DO NOTHING",
                    walletId, organizationId
            );
            return getOrCreateWallet(organizationId);
        }
    }

    /**
     * Stage 1: Reserves credits for a batch with row-level locking (SELECT ... FOR UPDATE).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void reserveCredits(UUID organizationId, BigDecimal credits, UUID batchId) {
        tenantContextService.applyTenantContext(organizationId);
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
                    "VALUES (?, ?, ?, ?, 'CHARGE', 'BATCH_JOB', ?, ?) ON CONFLICT (idempotency_key) DO NOTHING";
            jdbcTemplate.update(chargeSql, organizationId, walletId, "BATCH_CHARGE:" + batchId, creditsToCharge.negate(), batchId.toString(), newAvailable);
        }

        // Record refund entry if > 0
        if (creditsToRefund.compareTo(BigDecimal.ZERO) > 0) {
            String refundSql = "INSERT INTO wallet_transactions " +
                    "(organization_id, wallet_id, idempotency_key, amount, type, reference_type, reference_id, balance_after) " +
                    "VALUES (?, ?, ?, ?, 'REFUND', 'BATCH_JOB', ?, ?) ON CONFLICT (idempotency_key) DO NOTHING";
            jdbcTemplate.update(refundSql, organizationId, walletId, "BATCH_REFUND:" + batchId, creditsToRefund, batchId.toString(), newAvailable);
        }
    }

    /**
     * Reserves credits for a single certificate issuance.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void reserveSingleCertificate(UUID organizationId, BigDecimal credits, String certificateId) {
        tenantContextService.applyTenantContext(organizationId);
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

        jdbcTemplate.update("UPDATE wallets SET available_balance = ?, reserved_balance = ?, updated_at = NOW() WHERE id = ?",
                newAvailable, newReserved, walletId);

        String txnSql = "INSERT INTO wallet_transactions " +
                "(organization_id, wallet_id, idempotency_key, amount, type, reference_type, reference_id, balance_after) " +
                "VALUES (?, ?, ?, ?, 'HOLD', 'CERTIFICATE', ?, ?)";
        String idempotencyKey = "SINGLE_HOLD:" + certificateId;
        jdbcTemplate.update(txnSql, organizationId, walletId, idempotencyKey, credits.negate(), certificateId, newAvailable);
    }

    /**
     * Settles credits for a single certificate issuance.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void settleSingleCertificate(UUID organizationId, BigDecimal credits, String certificateId, boolean isSuccess) {
        tenantContextService.applyTenantContext(organizationId);
        String selectSql = "SELECT id, available_balance, reserved_balance FROM wallets WHERE organization_id = ? FOR UPDATE";
        Map<String, Object> wallet = jdbcTemplate.queryForMap(selectSql, organizationId);

        UUID walletId = (UUID) wallet.get("id");
        BigDecimal available = (BigDecimal) wallet.get("available_balance");
        BigDecimal reserved = (BigDecimal) wallet.get("reserved_balance");

        if (reserved.compareTo(credits) < 0) {
            // Nothing to settle
            return;
        }

        BigDecimal newReserved = reserved.subtract(credits);
        BigDecimal newAvailable = isSuccess ? available : available.add(credits);

        jdbcTemplate.update("UPDATE wallets SET available_balance = ?, reserved_balance = ?, updated_at = NOW() WHERE id = ?",
                newAvailable, newReserved, walletId);

        String txnType = isSuccess ? "CHARGE" : "REFUND";
        String idempotencyKey = (isSuccess ? "SINGLE_CHARGE:" : "SINGLE_REFUND:") + certificateId;
        BigDecimal amount = isSuccess ? credits.negate() : credits;

        String txnSql = "INSERT INTO wallet_transactions " +
                "(organization_id, wallet_id, idempotency_key, amount, type, reference_type, reference_id, balance_after) " +
                "VALUES (?, ?, ?, ?, ?, 'CERTIFICATE', ?, ?) ON CONFLICT (idempotency_key) DO NOTHING";
        jdbcTemplate.update(txnSql, organizationId, walletId, idempotencyKey, amount, txnType, certificateId, newAvailable);
    }

    /**
     * Top-up or adjust wallet credits (e.g. bonus, manual adjustment, or payment credit).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void topUpCredits(UUID organizationId, BigDecimal credits, String referenceType, String referenceId, String idempotencyKey) {
        tenantContextService.applyTenantContext(organizationId);
        getOrCreateWallet(organizationId);

        String selectSql = "SELECT id, available_balance FROM wallets WHERE organization_id = ? FOR UPDATE";
        Map<String, Object> wallet = jdbcTemplate.queryForMap(selectSql, organizationId);
        UUID walletId = (UUID) wallet.get("id");
        BigDecimal available = (BigDecimal) wallet.get("available_balance");

        BigDecimal newAvailable = available.add(credits);
        jdbcTemplate.update("UPDATE wallets SET available_balance = ?, updated_at = NOW() WHERE id = ?", newAvailable, walletId);

        String txnSql = "INSERT INTO wallet_transactions " +
                "(organization_id, wallet_id, idempotency_key, amount, type, reference_type, reference_id, balance_after) " +
                "VALUES (?, ?, ?, ?, 'TOP_UP', ?, ?, ?) ON CONFLICT (idempotency_key) DO NOTHING";
        jdbcTemplate.update(txnSql, organizationId, walletId, idempotencyKey, credits, referenceType, referenceId, newAvailable);
    }

    /**
     * Retrieves paginated transaction ledger entries for an organization.
     */
    @Transactional(readOnly = true)
    public List<WalletTransactionDto> getTransactionHistory(UUID organizationId, int limit, int offset) {
        tenantContextService.applyTenantContext(organizationId);
        String sql = "SELECT id, organization_id, wallet_id, idempotency_key, amount, type, reference_type, reference_id, balance_after, created_at " +
                "FROM wallet_transactions WHERE organization_id = ? " +
                "ORDER BY created_at DESC LIMIT ? OFFSET ?";

        return jdbcTemplate.query(sql, (rs, rowNum) -> new WalletTransactionDto(
                rs.getObject("id", UUID.class),
                rs.getObject("organization_id", UUID.class),
                rs.getObject("wallet_id", UUID.class),
                rs.getString("idempotency_key"),
                rs.getBigDecimal("amount"),
                rs.getString("type"),
                rs.getString("reference_type"),
                rs.getString("reference_id"),
                rs.getBigDecimal("balance_after"),
                rs.getTimestamp("created_at").toInstant()
        ), organizationId, limit, offset);
    }

    @Transactional(readOnly = true)
    public BigDecimal getAvailableBalance(UUID organizationId) {
        tenantContextService.applyTenantContext(organizationId);
        try {
            return jdbcTemplate.queryForObject(
                    "SELECT available_balance FROM wallets WHERE organization_id = ?",
                    BigDecimal.class,
                    organizationId
            );
        } catch (EmptyResultDataAccessException e) {
            return BigDecimal.ZERO;
        }
    }
}
