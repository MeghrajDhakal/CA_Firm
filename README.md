# D Bhattarai & Co | Institutional Web, Compliance & CA Practice Platform

A production-hardened **Java 25 + Spring Boot 4.2** modular monolith for **D Bhattarai & Co (Chartered Accountants)** serving Guwahati (Assam), Naharlagun (Arunachal Pradesh), and clients across Northeast India. Backed by **PostgreSQL 17 (`pgvector`)** and **Flyway** (`ddl-auto=validate`).

---

## Architecture Overview

1. **Public Institutional Site (`com.dbhattarai.firm.publicsite`)**
   - **Thymeleaf SSR + Self-Hosted Layered CSS (`styles.css` + `fonts.css`)**: Interactive compliance calendar & urgency radar, Guwahati & Naharlagun IST chamber status, accessible consultation & quick-callback forms, `<dialog>` drawer, and `light-dark()` theme tokens.
   - **Zero External CDN Fonts**: `Inter`, `Playfair Display`, and `Material Symbols Outlined` WOFF2 files are self-hosted under `src/main/resources/static/fonts/`.
2. **Internal Firm Portal & Billing (`com.dbhattarai.firm.portal`, `billing`)**
   - Strictly isolated RBAC (`ROLE_ADMIN`, `ROLE_EMPLOYEE`) with separate DTO projections (`AdminTaskDto` vs `EmployeeTaskDto`) and employee ownership enforcement.
   - Exact `BigDecimal` financial calculations and admin-only `.xlsx` (Apache POI template engine) & `.csv` (Apache Commons CSV) invoice exports.
3. **CA Practice Core (`com.dbhattarai.firm.practice`)**
   - Extended Client KYC (PAN, GSTIN, TAN, CIN/LLPIN), Engagement Tracker, 18-digit ICAI UDIN Registry (enforced before closing Audit mandates), and AES-256-GCM Encrypted Document Vault with MIME/magic-byte verification and 8-year Sec 44AA retention.
4. **AI Tools & pgvector RAG (`com.dbhattarai.firm.ai`)**
   - Spring AI `@Tool` adapters (`PublicAdvisoryTools`) cleanly wrapping public `@Service` beans (`ComplianceService`, `OfficeService`, `ConsultationService`, `StatutoryRagService`), plus public `/api/assistant/search` and `/api/assistant/ask` endpoints backed by `pgvector` in PostgreSQL 17 (with portable cosine-similarity fallback when `vector` extension is absent).
5. **Security & Compliance Controls (`com.dbhattarai.firm.security`)**
   - Per-request cryptographic CSP nonces (`script-src 'self' 'nonce-...'`, no `'unsafe-inline'` scripts, no external font origins).
   - CSRF protection across portal forms and authenticated `/api/portal/**`, `/api/billing/**`, `/api/consultations/inquiries` endpoints (`SameSite=Strict` cookies).
   - Fixed-window per-IP rate limiting (`429 Too Many Requests`) on public `POST` intake endpoints.
   - AES-256-GCM field-level PII encryption (`v1:...`) + HMAC-SHA256 blind indexes across client names, phones, PAN, GSTIN, TAN, notes, and WhatsApp URLs.
   - **Argon2id** (`bcprov-jdk18on`) password hashing, RFC 6238 **TOTP MFA** (`/portal/mfa`), append-only `audit_events` ledger, and env-driven `AdminBootstrapRunner`.

---

## Project Directory Structure

```text
.
├── .github/workflows/ci.yml              # CI matrix testing under Asia/Kolkata and UTC
├── docker-compose.yml                    # PostgreSQL 17 + pgvector (ca_firm / ca_firm_user)
├── pom.xml                               # Java 25, Spring Boot 4.2.0, Flyway, POI, Spring AI
├── docs/                                 # SDD, SRS, Knowledge Graph & Edge Test Report
└── src/
    ├── main/
    │   ├── java/com/dbhattarai/firm/
    │   │   ├── ai/                       # Spring AI @Tool adapters & pgvector RAG
    │   │   ├── billing/                  # Invoice service & XLSX/CSV exports (ROLE_ADMIN)
    │   │   ├── portal/                   # Users, Clients, Tasks & role-isolated DTOs
    │   │   ├── practice/                 # Engagements, UDIN registry & encrypted Doc Vault
    │   │   ├── publicsite/               # Landing page, Compliance, Offices & Consultations
    │   │   └── security/                 # SecurityConfig, CSP nonce, RateLimit, PII crypto, MFA, Audit
    │   └── resources/
    │       ├── application.yml           # Shared config (port 3000, CSRF/session/rate-limit)
    │       ├── application-dev.yml       # Local dev defaults aligned with docker-compose.yml
    │       ├── db/migration/             # Flyway V1, V2, V3 migrations
    │       ├── static/                   # CSS, self-hosted WOFF2 fonts, JS controllers & images
    │       └── templates/                # Thymeleaf views, portal login/MFA/dashboard & XLSX template
    └── test/                             # Integration tests (EmbeddedPostgres + MockMvc)
```

---

## Getting Started (Local Development)

### Prerequisites
- **Java 25 LTS** (no global Maven install required; use `./mvnw`)
- **Docker & Docker Compose**

### 1. Start PostgreSQL 17 (`pgvector`)
```bash
docker compose up -d
```
Wait until the `ca-firm-postgres` container is healthy (`ca_firm` database on `localhost:5432` with user `ca_firm_user`).

### 2. Run the Application
```bash
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev
# Application starts at http://localhost:3000
```
On first startup against an empty `users` table in the `dev` profile:
- If `APP_BOOTSTRAP_ADMIN_USERNAME` and `APP_BOOTSTRAP_ADMIN_PASSWORD` (12+ chars) are set, that `ROLE_ADMIN` user is provisioned.
- Otherwise in `dev` profile, `AdminBootstrapRunner` generates a one-time password for `partner.admin` and logs it once at startup.

### 3. Production Configuration Environment Variables
| Variable | Purpose |
| :--- | :--- |
| `PORT` | Server port (default `3000`) |
| `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` | PostgreSQL JDBC URL & credentials |
| `APP_ACTIVE_KEY_VERSION` / `APP_PII_KEY_RING` | Multi-key ring (`v1:...,v2:...`) for zero-downtime AES-256-GCM key rotation |
| `APP_PII_ENCRYPTION_KEY` | Base64-encoded 32-byte AES-256 key (required in `prod`) |
| `APP_HMAC_PEPPER` | Independent pepper for HMAC-SHA256 blind indexes (required in `prod`) |
| `TRUST_CLOUDFLARE_HEADER` | Set `true` behind Cloudflare to read `CF-Connecting-IP` from trusted proxies |
| `CLAMAV_ENABLED`, `CLAMAV_HOST`, `CLAMAV_PORT` | Optional `clamd` malware scanning for Vault uploads |
| `APP_BOOTSTRAP_ADMIN_USERNAME` / `_PASSWORD` | Initial `ROLE_ADMIN` credentials when `users` table is empty |
| `PUBLIC_POST_RATE_LIMIT` / `_WINDOW_SECONDS` | Rate limit quota per IP (default `5` per `600s`) |
| `VAULT_STORAGE_DIR` | Persistent volume directory for AES-256-GCM encrypted vault documents |

---

## Production Deployment

A production container & TLS reverse-proxy setup is provided:
- [Dockerfile](Dockerfile) — multi-stage Java 25 build with non-root user and persistent `/var/lib/ca-firm/vault` volume.
- [application-prod.yml](src/main/resources/application-prod.yml) — fail-closed secrets, secure `SameSite=Strict` cookies, native forwarded headers.
- [docker-compose.prod.yml](docker-compose.prod.yml) & [deploy/nginx.conf](deploy/nginx.conf) — PostgreSQL 17 (`pgvector`), app container, Nginx TLS proxy, and optional ClamAV (`--profile av`).
- [deploy/backup.sh](deploy/backup.sh) & [docs/BACKUP_AND_RETENTION.md](docs/BACKUP_AND_RETENTION.md) — Section 44AA 8-year backup, key custody, and restore runbook.

---

## Verification & Testing

Run the full JUnit 5 + MockMvc + EmbeddedPostgreSQL integration test suite (no external Docker DB required):

```bash
./mvnw clean test
```

Verify timezone-independent IST compliance calculations under a `UTC` JVM/OS clock:

```bash
TZ=UTC ./mvnw test -Duser.timezone=UTC
```
