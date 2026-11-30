# System Design Document (SDD)
## Migration from Node.js Prototype to Hardened Java 25 + Spring Boot 4.2 Platform

**Document ID:** `DBC-SDD-2026-1.1`  
**Organization:** D Bhattarai & Co, Chartered Accountants (Guwahati & Naharlagun)  
**Implemented Runtime:** **Java 25 LTS + Spring Boot 4.2.0 + PostgreSQL 17 (`pgvector`) + Flyway + Thymeleaf**  
**Status Legend:** Sections below distinguish **Implemented** architecture (`publicsite`, `portal`, `practice`, `billing`, `security`, `ai`) from **Target-State Blueprint** items (e.g., optional future migration to JTE bytecode templates, `/api/v1/public/**` URL versioning, external S3 + ClamAV scanning, or Caffeine/Brotli edge tuning).

> [!NOTE]
> The Express/EJS prototype originally lived in `website_redesign` (preserved on Git tag `archive/legacy-express-v1`). The production modular monolith now uses **Thymeleaf** templates under `src/main/resources/templates/` and preserves exact API route parity (`/api/compliance/**`, `/api/offices/**`, `/api/consultations/**`) rather than switching existing client routes to `/api/v1/public/**`.

---

## 1. Architectural Strategy: Java 25 Modular Monolith

### 1.1 Resolved Prototype Bottlenecks & Security Gaps
1. **Runtime Overhead & Asset Latency:** External Google Fonts / Material Symbols CDN links have been replaced with self-hosted WOFF2 fonts (`src/main/resources/static/fonts/` + `css/fonts.css`) and Java 25 Virtual Threads (`spring.threads.virtual.enabled=true`). *(Target-State: optional future JTE template compilation, Caffeine L1 fragment cache, and Brotli asset fingerprinting).*
2. **Dynamic Typing & Crash Surface:** Eliminated via Java records, Jakarta Bean Validation, `Clock` bound to `ZoneId.of("Asia/Kolkata")`, and `Map`-backed office lookups (eliminating `/constructor` prototype crashes, invalid `refDate` crashes, hardcoded FY, and `"false"` boolean coercion).
3. **Confidentiality & Persistence:** Protected via `SecurityConfig`, CSRF on session APIs, AES-256-GCM PII encryption (`v1:...`), Argon2id passwords, TOTP MFA, immutable `audit_events`, and Flyway PostgreSQL migrations (`V1`–`V3`).
4. **Build Duplication Hazard:** `scripts/build.js`, `dist/`, and root asset clones were removed; Maven (`./mvnw`) produces a single executable JAR.

### 1.2 Why Java 25 LTS + Spring Boot + JTE Solves Both Speed & Security
- **Faster Loading:**
  - **Pre-compiled JTE (Java Template Engine) Templates:** Templates compile directly to Java bytecode at build time—zero runtime parsing, zero reflection, **~5–10x faster HTML rendering** than interpreted EJS.
  - **Virtual Threads (Project Loom, Java 21/25):** `spring.threads.virtual.enabled=true` handles thousands of concurrent I/O requests with minimal memory footprint.
  - **Optional GraalVM Native Image (AOT):** Enables ~40–80ms cold start and <100MB RSS if deployed on serverless/containers.
  - **Zero-CDN Asset Pipeline:** Self-hosted WOFF2 fonts, inline SVG icons, Brotli/Gzip compression, and content-hashed immutable `Cache-Control` headers built via Gradle/Maven asset pipeline (eliminating root `./` and `dist/` duplication).
- **Stronger Security:**
  - **Spring Security 6 Filter Chain:** Mandatory fail-closed authorization (`denyAll` fallback for admin routes), CSRF, strict CORS, CSP nonce injection, HSTS, and zero framework leaks.
  - **Compile-Time Typed Records & Bean Validation:** Jackson strict deserialization + `enum` allowlists + Jakarta Validation eliminate type confusion, prototype lookup, and `NaN` bugs at the HTTP deserialization boundary.
  - **Database Encryption & ACID Persistence:** PostgreSQL 16 + Flyway + AES-256-GCM converter for PII fields + HikariCP connection pooling + transactional outbox.

---

## 2. High-Level System Architecture

```mermaid
flowchart TB
    CLIENT["Browser / Client Device"] -->|HTTPS / TLS 1.3 + HTTP/2 + Brotli| EDGE["Reverse Proxy / WAF (Nginx / Cloudflare)<br/>Static Asset Cache + TLS Termination"]

    EDGE --> APP

    subgraph APP["Java 25 / Spring Boot 3.5 Application (Virtual Threads Enabled)"]
        SEC["Spring Security Filter Chain<br/>CSP Nonce | HSTS | CORS Allowlist | Bucket4j Rate Limit | JWT/Session + MFA"]
        WEB["Public SSR Controller (JTE)<br/>GET / (ETag + Compressed HTML)"]
        API_PUB["Public REST API (/api/v1/public/**)<br/>Compliance | Offices | Consultation Intake"]
        API_AUTH["Authenticated CA Portal & Admin API (/api/v1/portal/**, /api/v1/admin/**)<br/>RBAC (@PreAuthorize) + Audit Interceptor"]

        subgraph MODULES["Modular Domain Packages (Spring Modulith Boundaries)"]
            MOD_COMP["compliance<br/>IST Rule Engine, Fiscal Calendar, CBDT Extensions"]
            MOD_CONS["consultation<br/>Validated Intake, CSPRNG RefID, Lead Triage, Outbox"]
            MOD_OFF["offices<br/>Guwahati & Naharlagun IST Schedule + Holiday Calendar"]
            MOD_PRACTICE["practice (CA Core)<br/>Client KYC, Engagements, UDIN Registry, Document Vault"]
            MOD_AUDIT["audit<br/>Immutable Security & Access Ledger"]
        end

        CACHE["Caffeine L1 Cache<br/>(Statutory Rules, Offices, Rendered Fragment Cache)"]
    end

    SEC --> WEB & API_PUB & API_AUTH
    WEB --> MOD_COMP & MOD_OFF & CACHE
    API_PUB --> MOD_COMP & MOD_CONS & MOD_OFF & CACHE
    API_AUTH --> MOD_CONS & MOD_PRACTICE & MOD_AUDIT

    MOD_COMP & MOD_CONS & MOD_OFF & MOD_PRACTICE & MOD_AUDIT -->|HikariCP + TLS| PG[("PostgreSQL 16<br/>Encrypted PII + JSONB Rules + Audit Log")]
    MOD_CONS -->|Outbox Worker| NOTIF["WhatsApp Business API / SMTP / SMS"]
    MOD_PRACTICE -->|Pre-Signed TLS| S3[("S3 / MinIO Object Vault<br/>SSE-KMS + ClamAV Scan")]
```

---

## 3. Codebase Migration Map (Node.js -> Java)

Every component in `/home/meghraj-dhakal/website_redesign` maps 1-to-1 into the Java Modular Monolith structure (`com.dbhattarai.platform`):

| Current Node.js Path | Java Target Package / File | Key Improvements |
| :--- | :--- | :--- |
| `server.js` | `Application.java`, `config/SecurityConfig.java`, `config/WebConfig.java`, `web/GlobalExceptionHandler.java` | Spring Security headers + CSP nonces; `@RestControllerAdvice` RFC 9457 JSON errors; removes `X-Powered-By`, CORS `*`, HTML stack traces. |
| `services/compliance-service/index.js` + `statutory-data.json` | `compliance/ComplianceController.java`, `compliance/ComplianceEngine.java`, `compliance/StatutoryRuleEntity.java`, `db/migration/V2__seed_statutory_rules.sql` | Uses `Clock` bound to `ZoneId.of("Asia/Kolkata")`, `LocalDate`, dynamic `IndianFiscalYear`, month-clamped `YearMonth`, strict `@Min/@Max` validation, Caffeine caching. |
| `services/consultation-service/index.js` | `consultation/ConsultationController.java`, `consultation/ConsultationService.java`, `consultation/ConsultationLeadEntity.java`, `consultation/AdminInquiryController.java` | Splits public `POST /book` & `POST /quick-callback` from authenticated `GET /api/v1/admin/inquiries`; CSPRNG IDs; strict phone digit validator; AES-256-GCM PII encryption; PostgreSQL storage. |
| `services/offices-service/index.js` | `offices/OfficesController.java`, `offices/OfficeStatusService.java`, `offices/OfficeEntity.java`, `offices/HolidayCalendar.java` | Enum-keyed `Map`/DB lookup (eliminates `/constructor` crash); state holiday support (Assam/Arunachal); accurate next-opening badge (e.g., Saturday night -> Monday 10:00 AM). |
| `src/views/*.ejs` & `partials/*.ejs` | `src/main/jte/pages/home.jte` & `src/main/jte/components/*.jte` | Bytecode-compiled JTE templates; canonical firm config injected directly from `FirmProperties`; built-in XSS context-aware escaping. |
| `src/public/css/styles.css` | `src/main/frontend/css/*.css` -> PostCSS/LightningCSS bundle -> `target/classes/static/css/styles.[hash].css` | Minified, fingerprinted, Brotli/Gzip pre-compressed CSS with `Cache-Control: public, max-age=31536000, immutable`. |
| `src/public/js/*.js` | `src/main/resources/static/js/*.js` (or TypeScript/esbuild bundled) | Fixes `app.js` error swallowing (`if (!res.ok)`), consumes canonical practice-area/office enums injected from server, removes duplicated fallback strings. |
| `scripts/build.js` + `dist/` + root clones | Maven/Gradle build (`frontend-maven-plugin` / `jte-maven-plugin`) | Eliminates triple file duplication (`src/`, `./`, `dist/`) entirely; builds single immutable executable JAR / Native binary. |
| `package.json` stub `"test"` | `src/test/java/com/dbhattarai/...` (JUnit 5 + MockMvc + Testcontainers PostgreSQL + ArchUnit) | Replaces dummy test with full unit, integration, security-header, timezone (`UTC` vs `IST`), and concurrency test suite. |

---

## 4. Security Architecture & Hardening Design

### 4.1 Security Filter Chain (`SecurityConfig.java`)
1. **Transport & Headers:**
   - Enforce HTTPS redirect + `Strict-Transport-Security: max-age=63072000; includeSubDomains; preload`.
   - Generate per-request 128-bit cryptographic nonce for inline `<script>` (the theme bootstrap script in `<head>`), enforcing strict CSP:
     `default-src 'self'; script-src 'self' 'nonce-{NONCE}'; style-src 'self'; img-src 'self' data:; font-src 'self'; connect-src 'self'; frame-ancestors 'none'; base-uri 'self'; form-action 'self';`
   - `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: strict-origin-when-cross-origin`, `Permissions-Policy: camera=(), microphone=(), geolocation=()`.
   - Remove `Server` / `X-Powered-By` headers via `application.yml` (`server.tomcat.remoteip` + custom header filter).
2. **CORS & CSRF:**
   - CORS explicitly restricted to configured production domain(s) (`https://dbhattarai.co.in`, `https://www.dbhattarai.co.in`) with allowed methods `GET, POST, PUT, PATCH, DELETE`.
   - Public stateless `POST` endpoints protected by **Bucket4j** IP/session rate limiting (`5 req / 10 min`) + honeypot / Turnstile verification when enabled; authenticated web dashboard protected by CSRF (`CookieCsrfTokenRepository` or session token) and `SameSite=Strict` cookies.
3. **Authentication & RBAC:**
   - Partners & Staff authenticate via Email/Membership ID + Argon2id password + **mandatory TOTP MFA**.
   - Clients authenticate via OTP / Email+Password + MFA for Document Vault access.
   - Endpoints under `/api/v1/admin/**` and `/actuator/**` fail closed unless authenticated with valid role (`@PreAuthorize`).

### 4.2 Field-Level Encryption & Audit Trail
- **Sensitive Columns (`AttributeConverter<String, String>`):** `client_name`, `client_phone`, `inquiry_notes`, `pan`, `gstin`, `tan` encrypted at application layer with **AES-256-GCM** (random 96-bit IV per value, key version tag `v1:...`) plus a deterministic **HMAC-SHA256 blind index** (`phone_hmac`, `pan_hmac`) for exact lookup without decrypting the table.
- **Audit Events:** AOP `@AuditedAction` interceptor + Spring Security authentication event listener write immutable rows to `audit_events` (`event_id`, `occurred_at_ist`, `actor_id`, `actor_role`, `ip_hash`, `action`, `resource_type`, `resource_id`, `outcome`).

---

## 5. Data Model & Database Schema (PostgreSQL 16 + Flyway)

```mermaid
erDiagram
    OFFICES ||--o{ CONSULTATION_BOOKINGS : receives
    OFFICES ||--o{ CALLBACK_REQUESTS : receives
    PRACTICE_AREAS ||--o{ STATUTORY_RULES : governs
    PRACTICE_AREAS ||--o{ CONSULTATION_BOOKINGS : categorizes
    CLIENTS ||--o{ ENGAGEMENTS : holds
    PRACTICE_AREAS ||--o{ ENGAGEMENTS : classifies
    ENGAGEMENTS ||--o{ DOCUMENTS : stores
    ENGAGEMENTS ||--o| UDIN_RECORDS : certified_by
    USERS ||--o{ ENGAGEMENTS : supervises
    USERS ||--o{ AUDIT_EVENTS : generates

    OFFICES {
        varchar id PK
        varchar name
        varchar state
        text address
        varchar email
        varchar phone
        time open_time_ist
        time close_time_ist
        jsonb operating_days
    }
    STATUTORY_RULES {
        varchar id PK
        varchar practice_area_id FK
        varchar frequency
        smallint due_day
        smallint due_month
        jsonb tranches_json
        varchar fixed_title
        varchar penalty_summary
        date effective_from
        date effective_to
    }
    CONSULTATION_BOOKINGS {
        varchar booking_ref PK
        text client_name_enc
        text client_phone_enc
        varchar phone_hmac
        varchar practice_area_id FK
        varchar office_id FK
        varchar mode
        text notes_enc
        varchar status
        timestamptz created_at
    }
    CLIENTS {
        uuid id PK
        varchar entity_name
        varchar constitution
        text pan_enc
        varchar pan_hmac UK
        text gstin_enc
        varchar state_code
        timestamptz created_at
    }
    ENGAGEMENTS {
        uuid id PK
        uuid client_id FK
        varchar practice_area_id FK
        varchar fiscal_year
        varchar status
        uuid partner_id FK
        date due_date_ist
    }
    UDIN_RECORDS {
        varchar udin PK
        uuid engagement_id FK
        varchar partner_membership_no
        timestamptz generated_at_ist
    }
    AUDIT_EVENTS {
        bigint seq_id PK
        timestamptz occurred_at_ist
        varchar actor_id
        varchar action
        varchar resource_type
        varchar resource_id
        varchar outcome
    }
```

---

## 6. High-Speed Loading & Frontend Delivery Architecture

To achieve **< 50ms TTFB** and **< 1.5s LCP**:
1. **Self-Hosted Font & Icon Optimization:**
   - Bundle subsetted `Inter` and `Playfair Display` `.woff2` files directly in `static/fonts/` with `font-display: swap` and `<link rel="preload" as="font" crossorigin>`.
   - Replace the ~180KB Google `Material Symbols Outlined` font stylesheet with an inline/external SVG symbol sprite (`<svg><use href="/assets/icons.svg#arrow_forward"/></svg>`) — eliminating both external network roundtrips AND raw ligature fallback text.
2. **Pre-rendered & Fragment-Cached JTE SSR:**
   - Static shell sections (`trust`, `services`, `about`, `footer`) are pure constant HTML rendered in microseconds by JTE; dynamic fragments (`offices` IST status and `compliance` initial snapshot) read from a **Caffeine 30-second TTL cache**, making `GET /` require **zero database queries** under normal traffic.
   - Compress responses with **Brotli (level 5) / Gzip** and return `ETag` + `304 Not Modified`.
3. **Zero Build Duplication:**
   - Single CSS/JS pipeline minified + fingerprinted via asset manifest (`styles.a1b2c3d4.css`, `app.e5f6g7h8.js`) with 1-year immutable cache headers (`Cache-Control: public, max-age=31536000, immutable`).
   - WebP responsive `<picture>` images (`ca-logo-256.webp`, `ca-partner-640.webp`) served with `Cache-Control: public, max-age=2592000`.
4. **Canonical Client-Server Contract:**
   - Server injects initial validated `complianceRules` and `officeStatuses` directly into a CSP-nonce `<script type="application/json" id="bootstrap-state">` block—eliminating the current 2 extra boot-time `fetch()` roundtrips (`/api/offices` and `/api/compliance/rules`) on initial page load!

---

## 7. Implemented Routes vs. Target-State v1 API Spec

> [!IMPORTANT]
> **Parity Route Alignment:** Currently implemented public routes preserve exact URL parity (`/health`, `/api/offices/**`, `/api/compliance/**`, `/api/consultations/**`, plus `/api/assistant/**`), and authenticated routes use `/portal/**`, `/api/portal/**`, `/api/billing/**`, and `/api/consultations/inquiries`. The `/api/v1/public/**` and `/api/v1/admin/**` paths below represent **Target-State** versioned aliases for future external consumers.

### 7.1 Public Endpoints (`/api/v1/public/**`)
| Method & Path | Query / Request DTO | Response / Validation Rules |
| :--- | :--- | :--- |
| `GET /api/v1/public/health` | — | `200 OK`: `{ status, version, timestampIst }` (no internal host/stack details). |
| `GET /api/v1/public/offices` | — | `200 OK`: list of offices + accurate IST `OfficeStatus` (`OPEN`, `CLOSED_AFTER_HOURS`, `CLOSED_SUNDAY`, `CLOSED_HOLIDAY`, `nextOpenDisplay`). |
| `GET /api/v1/public/offices/{slug}` | `slug` matches `[a-z0-9-]+` | `200 OK` or `404 ProblemDetail` (safe `Map` lookup). |
| `GET /api/v1/public/compliance/deadlines` | `?refDate=YYYY-MM-DD` (optional) | Validated ISO date in `Asia/Kolkata`; `400 ProblemDetail` on invalid date; includes dynamic `fiscalYear`, `quarter`, `daysLeft`, `urgencyCategory`. |
| `GET /api/v1/public/compliance/calendar` | `?year=2026&month=11` (`1..12` or `0..11` explicit) | Validates year `[2000..2100]`, month `[1..12]`; renders accurate monthly + annual markers (MCA only in Oct). |
| `POST /api/v1/public/consultations/book` | `BookConsultationRequest` (record) | Rate-limited (`429`); validates name, ≥8-digit phone, enum `practiceArea`, `officeId`, `mode`; returns `201` with CSPRNG `bookingId` + WhatsApp URL. |
| `POST /api/v1/public/consultations/quick-callback` | `QuickCallbackRequest` (record) | Validates name, ≥8-digit phone, topic enum; strips any client-supplied priority override; returns `201` with unique `callbackId`. |

### 7.2 Protected Staff / Admin Endpoints (`/api/v1/admin/**`)
- `GET /api/v1/admin/inquiries?type=booking|callback&status=NEW&page=0&size=20` (`@PreAuthorize("hasAnyRole('ASSOCIATE','MANAGER','PARTNER')")`) — returns decrypted & masked summary or full details audited in `audit_events`.
- `PATCH /api/v1/admin/inquiries/{id}/status` — updates triage workflow + records audit event.
- `POST /api/v1/admin/clients`, `POST /api/v1/admin/engagements/{id}/udin` — manages CA engagements and ICAI UDIN sign-off.

---

## 8. Phased Migration Execution Plan

| Phase | Deliverables | Exit Criteria / Verification |
| :--- | :--- | :--- |
| **Phase 1: Core Java Foundation & Parity** | Initialize Maven/Gradle Java 25 Spring Boot 3.5 project, Flyway PostgreSQL schema, `SecurityConfig`, `GlobalExceptionHandler`, JTE views matching `DESIGN.md`, self-hosted fonts/SVG icons, and `/api/v1/public/*` endpoints. | All **39/39** edge tests (rewritten as JUnit 5 + MockMvc + Testcontainers suite + `TZ=UTC` CI job) pass **100%**. |
| **Phase 2: Performance & Cutover** | Enable Virtual Threads, Caffeine caching, Brotli compression, HTTP/2 reverse proxy, and canonical `#bootstrap-state` JSON hydration; benchmark with k6 / wrk + Lighthouse. | TTFB ≤ 50ms p95, LCP ≤ 1.5s, zero Lighthouse accessibility/security deductions, 100% route parity with old Node.js endpoints (301/compatibility aliases if needed). |
| **Phase 3: CA Firm Operations Core** | Roll out Staff/Partner MFA login, encrypted `AdminInquiryController`, Client KYC master (PAN/GSTIN), Engagement & UDIN Registry, and S3/ClamAV Document Vault. | Penetration test & OWASP ASVS L2 check pass; audit log verifies all PII reads/mutations; 8-year backup retention verified. |
