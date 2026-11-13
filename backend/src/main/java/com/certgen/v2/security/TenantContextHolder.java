package com.certgen.v2.security;

import java.util.UUID;

/**
 * Thread-local storage for multi-tenant and superadmin context.
 */
public final class TenantContextHolder {

    private static final ThreadLocal<UUID> CURRENT_TENANT = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> SUPERADMIN_FLAG = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private TenantContextHolder() {
    }

    public static void setTenantId(UUID tenantId) {
        CURRENT_TENANT.set(tenantId);
    }

    public static UUID getTenantId() {
        return CURRENT_TENANT.get();
    }

    public static void clearTenantId() {
        CURRENT_TENANT.remove();
    }

    public static void setSuperAdmin(boolean isSuperAdmin) {
        SUPERADMIN_FLAG.set(isSuperAdmin);
    }

    public static boolean isSuperAdmin() {
        return Boolean.TRUE.equals(SUPERADMIN_FLAG.get());
    }

    public static void clear() {
        CURRENT_TENANT.remove();
        SUPERADMIN_FLAG.remove();
    }
}

