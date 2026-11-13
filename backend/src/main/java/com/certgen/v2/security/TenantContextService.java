package com.certgen.v2.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Service to explicitly apply or verify tenant cryptographic context in the active database session.
 */
@Service
public class TenantContextService {

    private final TenantContextSigner signer;
    private final JdbcTemplate jdbcTemplate;

    public TenantContextService(TenantContextSigner signer, JdbcTemplate jdbcTemplate) {
        this.signer = signer;
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Applies the HMAC-signed tenant context into PostgreSQL session using SET LOCAL.
     * Must be called within an active transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void applyTenantContext(UUID tenantId) {
        if (tenantId == null) {
            clearTenantContext();
            return;
        }

        String signature = signer.generateSignature(tenantId);
        jdbcTemplate.execute("SET LOCAL app.current_tenant_id = '" + tenantId + "';");
        jdbcTemplate.execute("SET LOCAL app.tenant_signature = '" + signature + "';");
        TenantContextHolder.setTenantId(tenantId);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void clearTenantContext() {
        jdbcTemplate.execute("SET LOCAL app.current_tenant_id = '';");
        jdbcTemplate.execute("SET LOCAL app.tenant_signature = '';");
        TenantContextHolder.clearTenantId();
    }
}

