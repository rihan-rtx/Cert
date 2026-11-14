package com.certgen.v2.service;

import com.certgen.v2.dto.CreditPackageDto;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Service
public class CreditPackageService {

    private final JdbcTemplate jdbcTemplate;

    public CreditPackageService(@Qualifier("superAdminJdbcTemplate") JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional(readOnly = true)
    public List<CreditPackageDto> getActivePackages() {
        String sql = "SELECT id, name, credits, price_inr, is_active, created_at FROM credit_packages WHERE is_active = TRUE ORDER BY price_inr ASC";
        return jdbcTemplate.query(sql, (rs, rowNum) -> new CreditPackageDto(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getBigDecimal("credits"),
                rs.getBigDecimal("price_inr"),
                rs.getBoolean("is_active"),
                rs.getTimestamp("created_at").toInstant()
        ));
    }

    @Transactional(readOnly = true)
    public CreditPackageDto getPackage(UUID packageId) {
        String sql = "SELECT id, name, credits, price_inr, is_active, created_at FROM credit_packages WHERE id = ?";
        return jdbcTemplate.queryForObject(sql, (rs, rowNum) -> new CreditPackageDto(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getBigDecimal("credits"),
                rs.getBigDecimal("price_inr"),
                rs.getBoolean("is_active"),
                rs.getTimestamp("created_at").toInstant()
        ), packageId);
    }

    @Transactional(readOnly = true)
    public List<CreditPackageDto> listAllPackages() {
        String sql = "SELECT id, name, credits, price_inr, is_active, created_at FROM credit_packages ORDER BY created_at DESC";
        return jdbcTemplate.query(sql, (rs, rowNum) -> new CreditPackageDto(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                rs.getBigDecimal("credits"),
                rs.getBigDecimal("price_inr"),
                rs.getBoolean("is_active"),
                rs.getTimestamp("created_at").toInstant()
        ));
    }

    @Transactional
    public CreditPackageDto createPackage(String name, BigDecimal credits, BigDecimal priceInr, boolean isActive) {
        UUID id = UUID.randomUUID();
        String sql = "INSERT INTO credit_packages (id, name, credits, price_inr, is_active, created_at) VALUES (?, ?, ?, ?, ?, NOW())";
        jdbcTemplate.update(sql, id, name, credits, priceInr, isActive);
        return getPackage(id);
    }

    @Transactional
    public CreditPackageDto updatePackage(UUID packageId, String name, BigDecimal credits, BigDecimal priceInr, boolean isActive) {
        String sql = "UPDATE credit_packages SET name = ?, credits = ?, price_inr = ?, is_active = ? WHERE id = ?";
        jdbcTemplate.update(sql, name, credits, priceInr, isActive, packageId);
        return getPackage(packageId);
    }
}
