#!/bin/bash
set -e

# PostgreSQL Role Initialization for Digital Certificate Generator v2
# Creates or updates passwords for tenant and superadmin connection pool roles

echo "Executing Digital Certificate Generator v2 database role initialization..."

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<-EOSQL
    DO \$\$
    BEGIN
        IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = '${DB_TENANT_USER:-app_tenant_user}') THEN
            CREATE ROLE ${DB_TENANT_USER:-app_tenant_user} WITH LOGIN PASSWORD '${DB_TENANT_PASSWORD:-tenant_password}';
            RAISE NOTICE 'Role % created successfully', '${DB_TENANT_USER:-app_tenant_user}';
        ELSE
            ALTER ROLE ${DB_TENANT_USER:-app_tenant_user} WITH PASSWORD '${DB_TENANT_PASSWORD:-tenant_password}';
            RAISE NOTICE 'Role % password updated', '${DB_TENANT_USER:-app_tenant_user}';
        END IF;

        IF NOT EXISTS (SELECT FROM pg_catalog.pg_roles WHERE rolname = '${DB_SUPERADMIN_USER:-app_superadmin_user}') THEN
            CREATE ROLE ${DB_SUPERADMIN_USER:-app_superadmin_user} WITH LOGIN PASSWORD '${DB_SUPERADMIN_PASSWORD:-superadmin_password}';
            RAISE NOTICE 'Role % created successfully', '${DB_SUPERADMIN_USER:-app_superadmin_user}';
        ELSE
            ALTER ROLE ${DB_SUPERADMIN_USER:-app_superadmin_user} WITH PASSWORD '${DB_SUPERADMIN_PASSWORD:-superadmin_password}';
            RAISE NOTICE 'Role % password updated', '${DB_SUPERADMIN_USER:-app_superadmin_user}';
        END IF;
    END
    \$\$;
EOSQL

echo "Role initialization complete."
