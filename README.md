# D Bhattarai & Co | Institutional Web, Compliance & CA Practice Platform

A production-hardened **Java 25 + Spring Boot 4.2** modular monolith for **D Bhattarai & Co (Chartered Accountants)** serving Guwahati (Assam), Naharlagun (Arunachal Pradesh), and clients across Northeast India. Backed by **PostgreSQL 17 (`pgvector`)** and **Flyway** (`ddl-auto=validate`).

---

## Architecture Overview

1. **Public Institutional Site (`com.dbhattarai.firm.publicsite`)**
   - **Thymeleaf SSR + Self-Hosted Layered CSS (`styles.css` + `fonts.css`)**: Interactive compliance calendar & urgency radar, Guwahati & Naharlagun IST chamber status, accessible consultation & quick-callback forms, `<dialog>` drawer, and `light-dark()` theme tokens.
   - **Zero External CDN Fonts**: `Inter`, `Playfair Display`, and `Material Symbols Outlined` WOFF2 files are self-hosted under `src/main/resources/static/fonts/`.
2. **Internal Firm Portal, Open Work Pool & Billing (`com.dbhattarai.firm.portal`, `billing`)**
   - Strictly isolated RBAC (`ROLE_ADMIN`, `ROLE_EMPLOYEE`, `ROLE_CLIENT`) with role-specific DTO projections (`AdminTaskDto` vs `EmployeeTaskDto`) and atomic open-pool claim/release endpoints.
   - Exact `BigDecimal` financial calculations and admin-only `.xlsx` (Apache POI) & `.csv` (Apache Commons CSV) invoice exports.
3. **CA Practice Core (`com.dbhattarai.firm.practice`)**
   - Extended Client KYC (PAN, GSTIN, TAN, CIN/LLPIN), Engagement Tracker, 18-digit ICAI UDIN Registry (enforced before closing Audit mandates), Transactional Notification Outbox, and AES-256-GCM Encrypted Document Vault with MIME/magic-byte validation, optional ClamAV scanning, and 8-year Sec 44AA retention.
4. **AI Tools & pgvector RAG (`com.dbhattarai.firm.ai`)**
   - Spring AI `@Tool` adapters (`PublicAdvisoryTools`) wrapping public services only (`ComplianceService`, `OfficeService`, `ConsultationService`, `StatutoryRagService`), plus public `/api/assistant/search` and `/api/assistant/ask` endpoints backed by `pgvector` in PostgreSQL 17 (with portable cosine-similarity fallback).
5. **Security, Operations & Compliance Controls (`com.dbhattarai.firm.security`, `config`)**
   - Per-request cryptographic CSP nonces (`script-src 'self' 'nonce-...'`, no `'unsafe-inline'` scripts), strict CSRF (`SameSite=Strict`), and fail-fast `ProductionSafetyValidator` in `prod`.
   - Failure-only reserve-and-refund rate limiting across `(username, IP)` and IP buckets, distributed guessing delay/alerts, forced temporary password rotation + mandatory TOTP MFA (`RFC 6238`), salted/peppered 10 single-use recovery codes, and session versioning.
   - Versioned AES-256-GCM field/vault encryption with CLI key rotation (`--app.rotate-keys=true`), HMAC-SHA256 blind indexes, immutable `audit_events` ledger with admin CSV export (CERT-In 180-day compliance), minimal public `/health`, and admin-only `/api/portal/system-status`.

---

## Project Directory Structure

```text
.
├── .github/
│   ├── dependabot.yml                    # Weekly updates for Maven, GitHub Actions, Docker & e2e npm
│   └── workflows/
│       ├── ci.yml                        # Maven tests (Asia/Kolkata & UTC), Docker build, advisory Gitleaks scan
│       ├── codeql.yml                    # Advisory CodeQL static analysis for Java
│       └── e2e.yml                       # On-demand & nightly Playwright E2E + age restore drill
├── deploy/
│   ├── backup.sh                         # age-encrypted PG + vault backup, 35d daily / 8yr monthly pruning, rclone offsite
│   ├── restore.sh                        # SHA-256 verification, age decryption, pg_restore + vault restore
│   ├── restore-drill.sh                  # Automated Docker + age end-to-end backup & restore verification drill
│   └── nginx.conf                        # TLS reverse proxy with POST-only limit_req & Cloudflare real_ip
├── docs/
│   ├── DEPLOYMENT.md                     # Render + Neon cloud deploy, Nginx/Cloudflare proxy, env vars & Go-Live Checklist
│   ├── BACKUP_AND_RETENTION.md           # Sec 44AA / CERT-In retention, age custody, restore drill & key rotation CLI
│   └── ...                               # SDD, SRS, Knowledge Graph & Edge Test Report
├── e2e/                                  # Playwright TypeScript smoke test suite + TOTP helper
├── docker-compose.yml                    # Local PostgreSQL 17 + pgvector dev database
├── docker-compose.prod.yml               # Hardened prod stack (read_only rootfs, no-new-privileges, resource limits)
├── docker-compose.e2e.yml                # Ephemeral prod-like E2E browser stack (test keys only)
├── Dockerfile                            # Multi-stage Java 25 build, non-root user, HEALTHCHECK, MaxRAMPercentage
├── render.yaml                           # $0 Free-Tier Render Blueprint (512 MB JVM, Neon Postgres, demo seeder)
└── src/                                  # Java 25 / Spring Boot 4.2 application, Flyway V1-V7 & integration tests
```

---

## Getting Started (Local Development)

### Prerequisites
- **Java 25 LTS** (use included `./mvnw`, no global Maven required)
- **Docker & Docker Compose** (optional for local integration tests; EmbeddedPostgres is used in `mvnw test`)

### 1. Start PostgreSQL 17 (`pgvector`)
```bash
docker compose up -d
```
Wait until `ca-firm-postgres` is healthy (`ca_firm` database on `localhost:5432`, user `ca_firm_user`).

### 2. Run the Application Locally
```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
# Application starts at http://localhost:3000
```
On first startup against an empty `users` table in `dev`:
- If `APP_BOOTSTRAP_ADMIN_USERNAME` and `APP_BOOTSTRAP_ADMIN_PASSWORD` (12+ chars) are set, that `ROLE_ADMIN` user is created (`must_change_password=true`).
- Otherwise `AdminBootstrapRunner` creates `partner.admin` with a random one-time password printed once to startup logs.

---

## Production Deploy, Backup, Restore & Key Rotation

### $0 Free-Tier Cloud Deployment (Render + Neon PostgreSQL)

Deploy the full production-hardened stack for **$0/month** using [`render.yaml`](render.yaml) + **Neon Serverless PostgreSQL**:

1. **Create a Free Neon PostgreSQL 17 Database:**
   - Create a free **PostgreSQL 17** project on [Neon](https://neon.tech) (choose `Singapore` to co-locate with `render.yaml`).
   - Copy the pooled or direct connection string (`postgresql://user:pass@ep-...neon.tech/neondb?sslmode=require`). No manual extension setup is needed: Flyway's `V3` migration enables `pgvector` automatically, and `DatabaseUrlEnvironmentPostProcessor` translates `DATABASE_URL` into `jdbc:postgresql://...` + `DB_USERNAME` + `DB_PASSWORD` at startup.
2. **Generate the 32-Byte Base64 AES-256-GCM Key:**
   ```bash
   openssl rand -base64 32
   ```
3. **Deploy via Render Blueprints (`render.yaml`):**
   - Open **Render Dashboard → Blueprints → New Blueprint Instance** and connect this GitHub repository.
   - `render.yaml` provisions the Docker Web Service on the Free plan (`SPRING_PROFILES_ACTIVE=prod`, 512 MB tuned `JAVA_OPTS`, auto-generated `APP_HMAC_PEPPER`, automatic `RENDER_EXTERNAL_URL` CORS fallback, `/health` probe, and `APP_DEMO_SEED_ENABLED=true`) and prompts for **3 secrets**:
     - `DATABASE_URL` — paste the `postgresql://...?sslmode=require` connection string from Neon.
     - `APP_PII_ENCRYPTION_KEY` — paste the 32-byte Base64 output from `openssl rand -base64 32`.
     - `APP_BOOTSTRAP_ADMIN_PASSWORD` — choose a strong initial admin password (`14+` characters, not a dictionary/default word).
4. **Complete First-Login Onboarding (`/portal/login`):**
   - Sign in as **`partner.admin`** with `APP_BOOTSTRAP_ADMIN_PASSWORD` → complete **forced password rotation** → scan the **TOTP MFA QR code** (or enter the Base32 secret in Google Authenticator / 1Password / Authy) → save the **10 single-use recovery codes** → enter the **pre-seeded demo workspace** (`DemoPortfolioSeeder` idempotently seeds 4 fictional Northeast India clients, open-pool & assigned tasks, statutory engagements, GST invoices, and 1 AES-256-GCM encrypted vault PDF).
5. **Free-Tier Notes:**
   - **15-Minute Idle Spin-Down:** Render Free pauses the container after 15 minutes without traffic; the first request after idle takes ~30–60 seconds while the JVM starts and passes `/health`.
   - **Ephemeral Container Disk vs. Persistent Neon DB:** All relational records (clients, tasks, engagements, GST invoices, UDINs, users/MFA, and `audit_events`) persist across deploys in **Neon PostgreSQL**. Render Free's container filesystem (`/var/lib/ca-firm/vault`) is **ephemeral** across restarts/redeploys—attach a persistent disk or use the self-hosted VPS stack below before storing live client vault files.

### Self-Hosted VPS Deployment (Docker Compose + Nginx)
Comprehensive step-by-step operational guides are maintained in:
- **[`docs/DEPLOYMENT.md`](docs/DEPLOYMENT.md)** — Nginx direct TLS vs. Cloudflare proxy, rate-limit parameters, fail-fast production startup checks, admin `/api/portal/system-status`, **Go-Live Checklist**, and CI/E2E workflow details.
- **[`docs/BACKUP_AND_RETENTION.md`](docs/BACKUP_AND_RETENTION.md)** — `age` encrypted backups (`deploy/backup.sh`), 35-day daily & 8-year monthly retention pruning, optional `rclone` offsite verification, full disaster restore (`deploy/restore.sh` & `deploy/restore-drill.sh`), zero-downtime AES key rotation CLI (`--app.rotate-keys=true`), and CERT-In 180-day audit retention & CSV export.

Quick reference commands:
```bash
# Build & deploy production stack (after populating .env & TLS certs)
docker compose -f docker-compose.prod.yml up -d --build

# Run encrypted backup (requires age public recipient key)
BACKUP_AGE_RECIPIENT="age1..." ./deploy/backup.sh

# Dry-run AES key rotation check (v1 -> v2)
java -jar /app/app.jar --app.rotate-keys=true --app.key-rotation.dry-run=true

# Execute live AES key rotation in batches
java -jar /app/app.jar --app.rotate-keys=true --app.key-rotation.batch-size=100
```

---

## Verification & Testing

Run the full JUnit 5 + MockMvc + EmbeddedPostgreSQL integration test suite (no external Docker DB required):

```bash
./mvnw -B clean test
```

Verify timezone-independent IST compliance calculations under a `UTC` JVM/OS clock:

```bash
TZ=UTC ./mvnw -B test -Duser.timezone=UTC
```

Run the Playwright browser end-to-end smoke suite against the containerized E2E stack:

```bash
docker compose -f docker-compose.e2e.yml up -d --build --wait
cd e2e && npm install && npx playwright install chromium && npx playwright test
docker compose -f docker-compose.e2e.yml down -v
```
