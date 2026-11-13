package com.certgen.v2.config;

import com.certgen.v2.security.TenantContextHolder;
import com.certgen.v2.security.TenantContextSigner;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

/**
 * Routes database connections between app_tenant_user and app_superadmin_user pools.
 * Applies cryptographic tenant HMAC session variables automatically when tenant transactions begin.
 */
public class TenantRoutingDataSource extends AbstractRoutingDataSource {

    public enum DataSourceType {
        TENANT,
        SUPERADMIN
    }

    private TenantContextSigner signer;

    public void setSigner(TenantContextSigner signer) {
        this.signer = signer;
    }

    @Override
    protected Object determineCurrentLookupKey() {
        if (TenantContextHolder.isSuperAdmin()) {
            return DataSourceType.SUPERADMIN;
        }
        return DataSourceType.TENANT;
    }

    @Override
    public Connection getConnection() throws SQLException {
        Connection target = super.getConnection();
        return wrapConnection(target);
    }

    @Override
    public Connection getConnection(String username, String password) throws SQLException {
        Connection target = super.getConnection(username, password);
        return wrapConnection(target);
    }

    private Connection wrapConnection(Connection target) {
        return (Connection) Proxy.newProxyInstance(
                TenantRoutingDataSource.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                new TenantConnectionInvocationHandler(target, signer)
        );
    }

    private static class TenantConnectionInvocationHandler implements InvocationHandler {
        private final Connection delegate;
        private final TenantContextSigner signer;

        TenantConnectionInvocationHandler(Connection delegate, TenantContextSigner signer) {
            this.delegate = delegate;
            this.signer = signer;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String methodName = method.getName();

            // When transaction begins (setAutoCommit(false)) or upon checkout, apply tenant context
            if ("setAutoCommit".equals(methodName) && args != null && args.length == 1) {
                Boolean autoCommit = (Boolean) args[0];
                Object result = method.invoke(delegate, args);
                if (Boolean.FALSE.equals(autoCommit)) {
                    applyTenantSessionVariables(delegate);
                }
                return result;
            }

            return method.invoke(delegate, args);
        }

        private void applyTenantSessionVariables(Connection conn) {
            if (TenantContextHolder.isSuperAdmin()) {
                return;
            }
            UUID tenantId = TenantContextHolder.getTenantId();
            if (tenantId != null && signer != null) {
                String signature = signer.generateSignature(tenantId);
                try (Statement stmt = conn.createStatement()) {
                    stmt.execute("SET LOCAL app.current_tenant_id = '" + tenantId + "';");
                    stmt.execute("SET LOCAL app.tenant_signature = '" + signature + "';");
                } catch (SQLException e) {
                    // Log or handle according to transaction state
                }
            }
        }
    }
}

