# Digital Certificate Generator v2 – Production Packaging & Deployment Runbook

**Document Version:** 2.0.0-PROD  
**Authoritative Architectural Specification:** `V2_UPDATE_PLAN.md` (v2.1.0-FROZEN)  
**Milestone:** 6.6 – Production Packaging & Containerization  
**Target Environment:** Docker Engine 24+ / Docker Compose v2+ / Kubernetes / Cloudflare & AWS SES  

---

## 1. System Overview & Architecture

Digital Certificate Generator v2 is packaged as a minimal, hardened, OCI-compliant container image running Eclipse Temurin JRE 21 on Alpine Linux. The application tier operates strictly as an unprivileged non-root user (`UID:GID 10001:10001`) with container-aware JVM memory management, dual HikariCP connection pools for strict PostgreSQL Row-Level Security (RLS), and transactional email delivery via Amazon SES.

```
                              [ Cloudflare Edge / WAF / CDN ]
                                             |
                               (HTTPS / Reverse Proxy Ingress)
                                             |
                                             v
                           +-----------------------------------+
                           |        Docker Host / Pod          |
                           |  +-----------------------------+  |
                           |  |  certgen-backend:2.0.0      |  |
                           |  |  (Spring Boot 3.3.5 / JRE21)|  |
                           |  |  - UID 10001 (appuser)      |  |
                           |  |  - PID 1 Graceful Shutdown  |  |
                           |  |  - /app/uploads (750)       |  |
                           |  +--------------+--------------+  |
                           |                 |                 |
                           |    (certgen_network: bridge)      |
                           |                 |                 |
                           |  +--------------v--------------+  |
                           |  |  certgen-postgres           |  |
                           |  |  (PostgreSQL 16 Alpine)     |  |
                           |  |  - postgres_data (volume)   |  |
                           |  |  - init-roles.sh (mounted)  |  |
                           |  +-----------------------------+  |
                           +-----------------------------------+
```

---

## 2. Pre-Flight Configuration & Secret Management

All production environments (`prod`, `production`, `staging`) strictly enforce fail-fast cryptographic secret validation at startup before application context initialization via `ProductionSecurityValidator`. The container will immediately terminate with an `IllegalStateException` if weak, placeholder, or improperly formatted secrets are detected.

### 2.1 Cryptographic Key Generation (CSPRNG)

Execute the following commands on a secure administrator workstation using OpenSSL or Java CSPRNG to generate production keys:

```bash
# 1. Generate JWT HMAC-SHA256 Secret (Base64-encoded, minimum 32 bytes / 256 bits)
openssl rand -base64 32

# 2. Generate Multi-Tenant Session Context HMAC Secret (Strict 64-hexadecimal characters / 32 bytes)
openssl rand -hex 32

# 3. Generate Strong Database Passwords (Minimum 24 random characters)
openssl rand -base64 24
```

> [!CAUTION]
> Never use human-authored phrases, dictionary words, sequential characters, or repeated bytes. `ProductionSecurityValidator` executes character-frequency analysis, repetition filters, and weak-key heuristic tests to reject low-entropy secrets.

### 2.2 Production Environment File (`.env`)

Copy the template from `.env.example` to `.env` and assign genuine production values:

```bash
cp .env.example .env
chmod 600 .env
```

Ensure the following mandatory variables are configured:

| Variable | Description | Requirement | Example |
| :--- | :--- | :--- | :--- |
| `SPRING_PROFILES_ACTIVE` | Active Spring profile | `prod` | `prod` |
| `PORT` | External HTTP port | Number | `8080` |
| `DB_HOST` | PostgreSQL hostname | Service name or IP | `postgres` |
| `DB_PORT` | PostgreSQL port | Port number | `5432` |
| `DB_NAME` | Database catalog name | Alphanumeric | `certgen` |
| `DB_ADMIN_USER` | Flyway / DDL superuser | Valid Postgres role | `postgres` |
| `DB_ADMIN_PASSWORD` | Superuser password | High-entropy string | *(Generated)* |
| `DB_TENANT_USER` | Dedicated tenant RLS user | Role with RLS constraints | `app_tenant_user` |
| `DB_TENANT_PASSWORD` | Tenant role password | High-entropy string | *(Generated)* |
| `DB_SUPERADMIN_USER` | Dedicated superadmin user | Platform admin role | `app_superadmin_user` |
| `DB_SUPERADMIN_PASSWORD` | Superadmin password | High-entropy string | *(Generated)* |
| `JWT_SECRET` | HMAC-SHA256 signing key | Base64 $\ge 32$ bytes | *(Generated)* |
| `APP_TENANT_HMAC_SECRET` | Context HMAC secret | Exactly 64 hex chars | *(Generated)* |
| `APP_SECURITY_TRUSTED_PROXIES` | Trusted reverse proxy CIDRs | Comma-separated CIDRs | `127.0.0.1/32,::1/128,10.0.0.0/8` |
| `APP_EMAIL_PROVIDER` | Transactional email provider | `ses` (or `smtp`) | `ses` |
| `APP_MAIL_SENDER_IDENTITY` | Verified SES sender identity | Valid email or domain | `noreply@yourdomain.com` |
| `AWS_SES_REGION` | AWS SES Region | AWS region code | `us-east-1` |
| `AWS_SES_ACCESS_KEY` | IAM Access Key ID | AWS IAM credential | `AKIAIOSFODNN7EXAMPLE` |
| `AWS_SES_SECRET_KEY` | IAM Secret Access Key | AWS IAM credential | *(Secret)* |
| `RAZORPAY_KEY_ID` | Razorpay Live Key ID | Live key (`rzp_live_*`) | `rzp_live_abc1234567890` |
| `RAZORPAY_KEY_SECRET` | Razorpay Live Secret | Live key secret | *(Secret)* |
| `RAZORPAY_WEBHOOK_SECRET` | Razorpay Webhook Secret | Webhook secret | *(Secret)* |

---

## 3. Container Image Building & Verification

### 3.1 Building the Production Image

Build the production Docker image using the root build context:

```bash
docker build -f backend/Dockerfile -t certgen-backend:2.0.0 .
```

### 3.2 Image Specification & Security Audit

Verify that the built artifact satisfies all M6.6 packaging constraints:

```bash
# 1. Verify Image Size (Compressed Content Size < 250 MB)
docker image ls certgen-backend:2.0.0

# 2. Verify Non-Root User Execution (UID/GID 10001:10001)
docker run --rm --entrypoint /bin/sh certgen-backend:2.0.0 -c "id"
# Output must show: uid=10001(appuser) gid=10001(appgroup)

# 3. Verify Directory Permissions (/app/uploads must be owned by 10001 with 750 permissions)
docker run --rm --entrypoint /bin/sh certgen-backend:2.0.0 -c "ls -ld /app/uploads"
# Output must show: drwxr-x--- 2 appuser appgroup /app/uploads

# 4. Verify JVM Container-Aware Memory Configuration
docker run --rm --entrypoint /bin/sh certgen-backend:2.0.0 -c "java -XX:+PrintFlagsFinal -version | grep -E 'UseContainerSupport|MaxRAMPercentage'"
```

---

## 4. Production Cutover Procedure

### 4.1 Step-by-Step Deployment

1. **Verify Ingress Proxies & Firewall:**
   Ensure incoming traffic routes through Cloudflare / AWS ALB and matches `APP_SECURITY_TRUSTED_PROXIES`.

2. **Initialize Volumes & Networks:**
   Start the database cluster first to allow role initialization and Flyway schema execution:
   ```bash
   docker compose -f docker-compose.prod.yml up -d postgres
   ```

3. **Verify Database Health:**
   Wait for the PostgreSQL container to transition to `healthy`:
   ```bash
   docker compose -f docker-compose.prod.yml ps postgres
   # Status must indicate: Up ... (healthy)
   ```

4. **Launch Application Tier:**
   Start the backend application container:
   ```bash
   docker compose -f docker-compose.prod.yml up -d backend
   ```

5. **Monitor Initial Startup & Flyway Migration:**
   ```bash
   docker compose -f docker-compose.prod.yml logs -f backend
   ```
   Confirm the following milestone events appear in sequence:
   - `The following 1 profile is active: "prod"`
   - `Admin-HikariCP - Start completed.`
   - `Database: jdbc:postgresql://postgres:5432/certgen (PostgreSQL 16.x)`
   - `Successfully validated 5 migrations`
   - `Current version of schema "public": 1.4`
   - `Tenant-HikariCP - Start completed.`
   - `SuperAdmin-HikariCP - Start completed.`
   - `Started CertGenV2Application in < 15.0 seconds`

6. **Validate Health & Security Endpoints:**
   ```bash
   # Public Health Probe (Must return HTTP 200 with status UP)
   curl -i http://localhost:8080/actuator/health

   # Actuator Metric Endpoint (Must return HTTP 401 Unauthorized for unauthenticated callers)
   curl -i http://localhost:8080/actuator/metrics
   ```

---

## 5. Graceful Shutdown & Zero-Downtime Operations

### 5.1 Graceful Shutdown Mechanics

The application is configured with:
- `server.shutdown: graceful`
- `spring.lifecycle.timeout-per-shutdown-phase: 20s`
- Exec-form entrypoint `["java", ...]` ensuring Java runs as **PID 1**

When receiving an OS `SIGTERM` signal:
1. Tomcat stops accepting new HTTP connections and allows active requests up to 20 seconds to complete.
2. Background asynchronous workers (Email Outbox, Batch Worker) complete in-flight transactions.
3. Hibernate JPA EntityManagerFactory flushes and closes pending units of work.
4. Dual HikariCP connection pools (`TenantPool`, `SuperAdminPool`, `AdminPool`) gracefully drain and close connections without abrupt socket terminations.

### 5.2 Graceful Stop Command

```bash
docker compose -f docker-compose.prod.yml stop -t 30 backend
```

Logs will confirm:
```
o.s.b.w.e.tomcat.GracefulShutdown : Commencing graceful shutdown. Waiting for active requests to complete
o.s.b.w.e.tomcat.GracefulShutdown : Graceful shutdown complete
j.LocalContainerEntityManagerFactoryBean : Closing JPA EntityManagerFactory
com.zaxxer.hikari.HikariDataSource : SuperAdmin-HikariCP - Shutdown completed.
com.zaxxer.hikari.HikariDataSource : Tenant-HikariCP - Shutdown completed.
com.zaxxer.hikari.HikariDataSource : Admin-HikariCP - Shutdown completed.
```

### 5.3 Zero-Downtime Rolling Update Considerations

In multi-instance environments (Kubernetes, AWS ECS, or Swarm):
1. Configure your load balancer or reverse proxy with health check probe: `GET /actuator/health`.
2. Set health check interval to 5s, deregistration delay to 15s.
3. Deploy new container version ($N+1$) alongside existing version ($N$).
4. Await $N+1$ container health probe passing (`HTTP 200 UP`).
5. Route traffic to $N+1$ and issue `SIGTERM` with 30s grace period to version $N$.

---

## 6. Database Backup & Disaster Recovery

### 6.1 Consistent Logical Backup

To perform a hot, consistent logical backup preserving the `internal_security` schema and RLS policies:

```bash
# Set timestamp variable
TIMESTAMP=$(date +"%Y%m%d_%H%M%S")

# Execute pg_dump from within the isolated database network
docker compose -f docker-compose.prod.yml exec -T postgres \
  pg_dump -U postgres -d certgen -F c -b -v \
  > "backup_certgen_${TIMESTAMP}.dump"
```

### 6.2 Database Restoration Procedure

In the event of database disaster recovery:

1. Stop application containers to prevent concurrent writes:
   ```bash
   docker compose -f docker-compose.prod.yml stop backend
   ```

2. Re-create the clean target database:
   ```bash
   docker compose -f docker-compose.prod.yml exec -T postgres \
     psql -U postgres -c "DROP DATABASE IF EXISTS certgen;"
   docker compose -f docker-compose.prod.yml exec -T postgres \
     psql -U postgres -c "CREATE DATABASE certgen WITH OWNER postgres ENCODING 'UTF8';"
   ```

3. Restore from the logical dump:
   ```bash
   docker compose -f docker-compose.prod.yml exec -T postgres \
     pg_restore -U postgres -d certgen -v --clean --if-exists \
     < "backup_certgen_${TIMESTAMP}.dump"
   ```

4. Re-execute role verification if migrating to fresh infrastructure:
   ```bash
   docker compose -f docker-compose.prod.yml exec -T postgres /docker-entrypoint-initdb.d/01-init-roles.sh
   ```

5. Restart application backend:
   ```bash
   docker compose -f docker-compose.prod.yml start backend
   ```

---

## 7. Rollback Playbook

If a critical issue occurs after a production deployment cutover:

### 7.1 Fast Image Rollback (No Schema Changes)

If the database schema has not drifted (application bug only):
1. Update image tag in `docker-compose.prod.yml` to previous stable tag (e.g., `certgen-backend:1.9.9`).
2. Restart backend:
   ```bash
   docker compose -f docker-compose.prod.yml up -d --no-deps backend
   ```
3. Verify healthcheck:
   ```bash
   curl -i http://localhost:8080/actuator/health
   ```

### 7.2 Full Rollback (Schema Drift / Destructive Bug)

If database migrations occurred that are incompatible with the previous release:
1. Stop backend immediately:
   ```bash
   docker compose -f docker-compose.prod.yml stop backend
   ```
2. Restore database from pre-deployment backup (Section 6.2).
3. Roll back image tag in `docker-compose.prod.yml`.
4. Start backend:
   ```bash
   docker compose -f docker-compose.prod.yml up -d backend
   ```
5. Verify health:
   ```bash
   curl -i http://localhost:8080/actuator/health
   ```

---

## 8. Incident Response & Troubleshooting

| Symptom | Probable Cause | Corrective Action |
| :--- | :--- | :--- |
| Container exits with code 1 immediately | Insecure or missing JWT/HMAC secrets | Check `docker logs certgen-backend`. Regenerate secrets using `openssl rand` meeting entropy requirements. |
| Container exits with `IllegalStateException: Mock email provider prohibited` | `APP_EMAIL_PROVIDER=mock` in prod | Set `APP_EMAIL_PROVIDER=ses` and configure AWS credentials. |
| Container exits with `IllegalStateException: Production requires live razorpay key` | Razorpay test key in prod | Set live credentials `RAZORPAY_KEY_ID=rzp_live_*` in `.env`. |
| `/actuator/health` returns HTTP 503 DOWN | Database connection pool unreachable | Check `docker logs certgen-postgres` and verify `DB_HOST`, `DB_PORT`, and credentials. |
| `AccessDeniedException` during template upload | `/app/uploads` volume permissions mismatch | Ensure mounted host volume is writable by UID 10001 (`chown -R 10001:10001 /app/uploads`). |
| Healthcheck fails after 15s | Container startup exceeds start-period | Inspect CPU throttling and memory limits; verify database indexing. |
