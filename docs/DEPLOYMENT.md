# Production Deployment, Security Controls & Proxy Configuration Guide

This runbook documents **$0 Free-Tier Cloud Deployment (Render + Neon PostgreSQL)** as well as self-hosted production reverse-proxy networking, rate limiting, fail-fast startup guards, operational diagnostics, authentication hardening, and the pre-launch go-live checklist for the **D Bhattarai & Co Platform** (`dbhattarai-firm-platform`).

---

## 1. $0 Free-Tier Cloud Deployment (Render + Neon PostgreSQL)

The repository includes a ready-to-deploy [`render.yaml`](../render.yaml) Blueprint tuned for **Render Free** (512 MB Docker Web Service) paired with **Neon Free Serverless PostgreSQL 17**:

### Step 1 — Provision Neon Serverless PostgreSQL 17
1. Sign in to [Neon](https://neon.tech) and create a free project targeting **PostgreSQL 17** (select the `Singapore` region to match `render.yaml`).
2. Copy the connection URI (`postgresql://user:pass@ep-...neon.tech/neondb?sslmode=require`).
3. **Automatic `pgvector` & URI Translation:** You do not need to run manual SQL or reformat the URI. Flyway's `V3` migration enables `CREATE EXTENSION IF NOT EXISTS vector` automatically, and `DatabaseUrlEnvironmentPostProcessor` converts `DATABASE_URL=postgresql://...` (or `postgres://...`) into `DB_URL=jdbc:postgresql://...`, `DB_USERNAME`, and `DB_PASSWORD` before Spring Data / Flyway initialize.

### Step 2 — Generate the 32-Byte Base64 AES Key
Generate an independent 256-bit key for AES-256-GCM PII & document vault encryption:
```bash
openssl rand -base64 32
```

### Step 3 — Deploy via Render Blueprints (`render.yaml`)
1. Open [Render Dashboard → Blueprints](https://dashboard.render.com/blueprints), click **New Blueprint Instance**, and select this GitHub repository.
2. `render.yaml` pre-configures:
   - `SPRING_PROFILES_ACTIVE=prod`, `SESSION_COOKIE_SECURE=true`, `VAULT_STORAGE_DIR=/var/lib/ca-firm/vault`, `CLAMAV_ENABLED=false`
   - 512 MB container-safe JVM flags (`JAVA_OPTS`: `-Xms128m -Xmx256m -XX:MaxMetaspaceSize=128m -XX:ReservedCodeCacheSize=48m -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError`), leaving native memory headroom for Argon2id password hashing
   - Auto-generated 256-bit `APP_HMAC_PEPPER` (`generateValue: true`), `APP_BOOTSTRAP_ADMIN_USERNAME=partner.admin`, and `APP_DEMO_SEED_ENABLED=true`
   - Automatic `CORS_ALLOWED_ORIGINS` fallback to Render's built-in `RENDER_EXTERNAL_URL` + Neon-friendly HikariCP pool timeouts (`max-lifetime=240000`, `keepalive-time=60000`) in `application-prod.yml`
3. Supply the **3 prompted secrets** (`sync: false`, never stored in Git):
   - **`DATABASE_URL`** — paste the `postgresql://...?sslmode=require` URI from Neon.
   - **`APP_PII_ENCRYPTION_KEY`** — paste the Base64 key from `openssl rand -base64 32`.
   - **`APP_BOOTSTRAP_ADMIN_PASSWORD`** — enter a strong initial password (`14+` characters; weak/default passwords fail `ProductionSafetyValidator` at boot).
4. Click **Apply** and wait for the Docker build and `/health` check to turn **Live**.

### Step 4 — First-Login Flow (`/portal/login`)
1. Navigate to `https://<your-service>.onrender.com/portal/login` and sign in as **`partner.admin`** using `APP_BOOTSTRAP_ADMIN_PASSWORD`.
2. **Forced Password Rotation:** Set a permanent admin password (invalidating the bootstrap credential).
3. **Mandatory TOTP MFA Enrollment:** Scan the RFC 6238 QR code (or copy the Base32 secret) into an authenticator app and submit a 6-digit verification code.
4. **Recovery Codes:** Copy and store the **10 single-use recovery codes** shown once on screen.
5. **Pre-Seeded Demo Workspace:** Land directly in the Firm Portal populated idempotently by `DemoPortfolioSeeder` (`APP_DEMO_SEED_ENABLED=true` when `clients` is empty): 4 fictional Guwahati & Naharlagun clients, open-pool & assigned tasks, statutory engagements, 18% GST invoices, and 1 AES-256-GCM encrypted vault PDF (`brahmaputra-tea-form3cd-workpaper.pdf`). Set `APP_DEMO_SEED_ENABLED=false` before deploying a clean live client database.

### Free-Tier Operational Notes
- **15-Minute Idle Spin-Down:** Render Free spins down web containers after 15 minutes of inactivity. Expect a ~30–60 second cold start on the first visit while the container boots and passes `/health`. Neon Serverless compute also auto-suspends and wakes transparently within HikariCP's `30s` `connection-timeout`.
- **Ephemeral Container Filesystem vs. Persistent Neon DB:** All PostgreSQL data (clients, tasks, engagements, invoices, UDINs, MFA credentials, and `audit_events`) persists across redeploys in Neon. However, Render Free container storage (`/var/lib/ca-firm/vault`) is **ephemeral**—vault PDF/XLSX blobs uploaded at runtime are lost when the container restarts or redeploys (only their DB metadata remains). Attach a persistent Render Disk (paid plan) or deploy via the self-hosted VPS runbook below before ingesting live client documents.

---

## 2. Real Visitor IP Resolution Architecture

The application resolves client IPs in a single place (`ClientIpResolver.resolveClientIp(HttpServletRequest)`), reading `request.getRemoteAddr()`. Because Spring Boot runs behind Tomcat with:

```yaml
server:
  forward-headers-strategy: native
  tomcat:
    remoteip:
      internal-proxies: <RFC1918 + loopback regex>
      remote-ip-header: x-forwarded-for
      protocol-header: x-forwarded-proto
```

Tomcat unwraps trusted private-proxy `X-Forwarded-For` headers before servlet filters run. Therefore:
- Application filters (`PublicPostRateLimitFilter`, `AuthRateLimitFilter`), failure handlers, and `AuditService` always see the true client IP without trusting raw external headers inside Java.
- Cloudflare proxy trust belongs strictly at the Nginx perimeter (`ngx_http_realip_module`), never inside the Java application.

---

## 3. Nginx Modes: Direct TLS vs. Cloudflare Proxy

### Mode A — Direct TLS Termination (Default in `deploy/nginx.conf`)
Clients connect straight to Nginx on ports 80/443:
- Keep all `# set_real_ip_from` / `real_ip_header CF-Connecting-IP;` lines commented in `deploy/nginx.conf`.
- Nginx forwards `$remote_addr` in `X-Forwarded-For` to `app:3000`.
- Restrict origin security groups/firewalls to ports 80/443 only (do not expose port 3000 publicly).

### Mode B — Proxied Behind Cloudflare ("Orange Cloud")
1. In `deploy/nginx.conf`, uncomment the Cloudflare `set_real_ip_from` IPv4/IPv6 CIDR lines, `real_ip_header CF-Connecting-IP;`, and `real_ip_recursive on;`.
2. Refresh Cloudflare IP ranges against <https://www.cloudflare.com/ips/> before applying.
3. Configure origin firewall rules / Authenticated Origin Pulls (mTLS) so only Cloudflare edge IPs can reach port 443 on Nginx.
4. Reload Nginx cleanly: `nginx -t && nginx -s reload`.

---

## 4. Environment Configuration Reference

| Variable | Profile / Default | Description |
| :--- | :--- | :--- |
| `PORT` | `3000` | HTTP server listen port |
| `DATABASE_URL` | Optional (`postgresql://...`) | Cloud PostgreSQL URI (Neon/Render); auto-converted to `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | Required in `prod` (if `DATABASE_URL` unset) | PostgreSQL 17 JDBC URL and credentials |
| `DB_POOL_MAX_SIZE`, `DB_POOL_MIN_IDLE` | `5`, `1` (`prod`) | HikariCP pool sizing tuned for Neon Serverless & 512 MB containers |
| `APP_ACTIVE_KEY_VERSION` | `v1` | Active key label used for all new PII & vault writes |
| `APP_PII_ENCRYPTION_KEY` | Required in `prod` | Base64 32-byte AES-256-GCM key matching active key version |
| `APP_PII_KEY_RING` | Optional (`v1:b64,v2:b64`) | Comma-separated AES key versions for zero-downtime key rotation |
| `APP_HMAC_PEPPER` | Required in `prod` | Independent pepper for HMAC-SHA256 blind indexes (never equal to AES key) |
| `CORS_ALLOWED_ORIGINS` | `${RENDER_EXTERNAL_URL}` fallback, else `https://dbhattarai.co.in,https://www.dbhattarai.co.in` | Comma-separated production HTTPS origins (`localhost` & `*` blocked in `prod`) |
| `SESSION_COOKIE_SECURE` | `true` (`prod`) | Enforces `Secure` flag on `DBC_SESSION` cookies (`false` blocked in `prod`) |
| `VAULT_STORAGE_DIR` | `/var/lib/ca-firm/vault` | Persistent encrypted vault volume (must not be under `java.io.tmpdir`) |
| `BACKUP_STATUS_FILE` | `/var/lib/ca-firm/vault/.last-backup-timestamp` | Marker file read by `/api/portal/system-status` |
| `CLAMAV_ENABLED`, `CLAMAV_HOST`, `CLAMAV_PORT` | `false`, `clamav`, `3310` | Optional `clamd` malware daemon (start compose with `--profile av`) |
| `APP_DEMO_SEED_ENABLED` | `false` (`true` in `render.yaml`) | Idempotently seeds fictional portfolio demo workspace when `clients` table is empty |
| `APP_BOOTSTRAP_ADMIN_USERNAME` | Empty after initial boot | Initial `ROLE_ADMIN` username (when `users` table is empty) |
| `APP_BOOTSTRAP_ADMIN_PASSWORD` | Empty after initial boot | Initial admin password (>= 12 chars, weak/default values blocked in `prod`) |
| `APP_BOOTSTRAP_FORCE_PASSWORD_CHANGE` | `true` | Forces password change + MFA enrollment on initial admin sign-in |
| `AUTH_RATE_LIMIT_USER_IP`, `AUTH_RATE_LIMIT_IP` | `5`, `30` | Failure-only auth budgets per `(username, IP)` and per IP |
| `AUTH_RATE_WINDOW_SECONDS` | `900` | Window duration in seconds (15 minutes) |
| `AUTH_RATE_LIMIT_USERNAME_GLOBAL` | `20` | Distributed guessing alert & delay threshold across all IPs |
| `AUTH_RATE_WINDOW_USERNAME_GLOBAL_SECONDS` | `900` | Window for distributed guessing monitor |
| `AUTH_RATE_LIMIT_USERNAME_MAX_DELAY_MS` | `3000` | Progressive virtual-thread delay ceiling (ms) |
| `PUBLIC_POST_RATE_LIMIT`, `PUBLIC_POST_RATE_WINDOW_SECONDS` | `5`, `600` | Public consultation/callback/AI POST limit per IP |
| `MAX_ACTIVE_TASKS_PER_EMPLOYEE` | `10` | Per-employee open task claim ceiling |

---

## 5. Production Fail-Fast Startup Checks & Diagnostics

### Fail-Fast Validator (`ProductionSafetyValidator`, active in `prod`)
At startup in `prod`, the application refuses to boot with an explicit error if any unsafe condition is detected:
- `CORS_ALLOWED_ORIGINS` is blank or contains `localhost`, loopback IPs, or `*`.
- `SESSION_COOKIE_SECURE` is `false`.
- `VAULT_STORAGE_DIR` resolves inside `java.io.tmpdir` (`/tmp`) or is not writable (verified via create/delete probe).
- `APP_BOOTSTRAP_ADMIN_PASSWORD` is shorter than 12 characters or matches a known weak/default password.
- `CLAMAV_ENABLED=true` while the `clamd` daemon is unreachable (`zPING` fails).

### Public `/health` vs. Admin `/api/portal/system-status`
- `GET /health` is public for container/load-balancer probes (`Dockerfile` `HEALTHCHECK`) and intentionally stays minimal: verifies `SELECT 1` DB reachability silently and returns only `"healthy"` / `"unhealthy"` + service status labels (never exposing internal versions, paths, keys, or exceptions).
- `GET /api/portal/system-status` requires `ROLE_ADMIN` + MFA verification and reports:
  - `dbReachable` (`true`/`false`)
  - `keyRing` (`loaded`, `activeVersion`, `versions[]` — **never key material**)
  - `vaultWritable` (`true`/`false`)
  - `clamav` (`enabled`, `reachable`, `status`)
  - `pendingFlywayMigrations` (must be `0`)
  - `outboxBacklogCount` (`PENDING` count in `notification_outbox`)
  - `lastBackupTimestamp` (read from `BACKUP_STATUS_FILE` written by `deploy/backup.sh`)

### Container Hardening (`Dockerfile` & `docker-compose.prod.yml`)
- Runs as non-root UID/GID `10001` (`cafirm`) on a read-only root filesystem (`read_only: true`), with `cap_drop: [ALL]`, `no-new-privileges:true`, a `tmpfs` `/tmp` mount, and a persistent `/var/lib/ca-firm/vault` volume.
- JVM container sizing uses `-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -XX:InitialRAMPercentage=50.0 -XX:+ExitOnOutOfMemoryError`.

---

## 6. Rate Limiting, Credential Lifecycle & Audit Export

1. **Nginx Edge (`deploy/nginx.conf`):** Uses `map $request_method $portal_auth_limit_key` so `limit_req zone=portal_auth burst=10 nodelay` (`10r/m`, HTTP `429`) protects `POST /portal/login` and `POST /portal/mfa` without throttling normal `GET` views.
2. **Reserve-and-Refund Auth Limiter (`AuthRateLimitFilter`):** Atomically reserves budget BEFORE authentication runs and refunds/resets cleanly on valid sign-in.
3. **Bootstrap & Staff Onboarding:** Both the bootstrapped admin and admin-created staff accounts start with `must_change_password = true`, forcing immediate password rotation and RFC 6238 TOTP MFA enrollment (with 10 single-use recovery codes shown once). Already-enrolled accounts must clear MFA **before** rotating an admin-reset temporary password.
4. **Audit Ledger & CSV Export (CERT-In):** `audit_events` captures authentication, PII reads, billing/UDIN mutations, vault activity, key rotations, and CSV exports (`GET /api/portal/audit-events/export?from=YYYY-MM-DD&to=YYYY-MM-DD`, admin-only & self-audited). Deletes are not exposed through the application. See [`docs/BACKUP_AND_RETENTION.md`](./BACKUP_AND_RETENTION.md) for the >= 180-day online + 8-year archival retention policy.

---

## 7. Pre-Launch Go-Live Checklist (Self-Hosted VPS)

Complete every item before pointing production DNS traffic to the host:

1. **Secrets & Keys Generated Offline:** Generate independent 32-byte `APP_PII_ENCRYPTION_KEY`, random `APP_HMAC_PEPPER` (64+ chars), strong Postgres `DB_PASSWORD`, and initial `APP_BOOTSTRAP_ADMIN_PASSWORD` (>= 16 random chars). Store master copies in an external password manager / cloud KMS — **never in the Git repo or backup directory**.
2. **Age Backup Keypair Provisioned:** Generate backup keypair (`age-keygen -o backup-identity.txt`). Place ONLY the public key (`age1...`) on the production server in cron env `BACKUP_AGE_RECIPIENT`. Keep `backup-identity.txt` offline in hardware/vault custody.
3. **TLS Certificates & Nginx Mode Verified:** Install valid TLS `fullchain.pem` / `privkey.pem` under `${TLS_CERT_DIR:-./deploy/certs}`. Enable Cloudflare `set_real_ip_from` + `CF-Connecting-IP` in `deploy/nginx.conf` ONLY if proxied behind Cloudflare, and lock origin firewall to Cloudflare/443.
4. **Environment & Prod Profile Validated:** Set `SPRING_PROFILES_ACTIVE=prod`, real HTTPS origins in `CORS_ALLOWED_ORIGINS`, `SESSION_COOKIE_SECURE=true`, and `VAULT_STORAGE_DIR=/var/lib/ca-firm/vault`. If scanning uploads with ClamAV, launch with `docker compose -f docker-compose.prod.yml --profile av up -d` and set `CLAMAV_ENABLED=true`.
5. **Boot Stack & Complete Initial Admin Onboarding:** Run `docker compose -f docker-compose.prod.yml up -d --build`, monitor `docker compose -f docker-compose.prod.yml ps` until `app` shows `(healthy)`, sign in immediately at `/portal/login`, rotate the bootstrap password, enroll TOTP MFA, store the 10 recovery codes offline, and remove `APP_BOOTSTRAP_ADMIN_PASSWORD` from `.env` (or redeploy with it empty).
6. **Verify `/health` & `/api/portal/system-status`:** Confirm public `GET /health` returns HTTP `200` without leaking internal data, and admin `GET /api/portal/system-status` reports `dbReachable: true`, `vaultWritable: true`, `pendingFlywayMigrations: 0`, and expected `keyRing.versions`.
7. **Configure Scheduled Backup + Offsite Sync & Run Restore Drill:** Install nightly cron invoking `deploy/backup.sh` with `BACKUP_AGE_RECIPIENT` and `BACKUP_RCLONE_REMOTE`, confirm `/var/lib/ca-firm/vault/.last-backup-timestamp` updates in System Status, and pass a staging run of `deploy/restore-drill.sh` before ingesting live client documents.
8. **Verify Automated Audit Export Workflow:** Confirm `GET /api/portal/audit-events/export` downloads valid CSV and records `AUDIT_EVENTS_EXPORTED` in `audit_events`, verifying CERT-In 180-day online retention capacity on the Postgres volume.
