# Software Requirements Specification (SRS)
## D Bhattarai & Co — Chartered Accountancy Digital Practice, Compliance & Client Portal Platform

**Document ID:** `DBC-SRS-2026-1.1`  
**Standard Alignment:** ISO/IEC/IEEE 29148:2018  
**Organization:** D Bhattarai & Co, Chartered Accountants (Guwahati, Assam & Naharlagun, Arunachal Pradesh)  
**Implemented Platform:** **Java 25 LTS + Spring Boot 4.2.0 + Thymeleaf + PostgreSQL 17 (`pgvector`) + Flyway**

> [!NOTE]
> **Implementation vs. Target-State Scope:** Core public parity (`FR-PORTAL`, `FR-COMP`, `FR-CONS`, `FR-OFF`), staff/admin/client RBAC (`ROLE_ADMIN`, `ROLE_EMPLOYEE`, `ROLE_CLIENT`), invoicing (`BigDecimal` + XLSX/CSV), PII encryption (`AES-256-GCM` with `v1`/`v2` key-ring rotation), Argon2id, fail-closed TOTP MFA, immutable audit logging (`audit_events`), engagement tracker, 18-digit ICAI UDIN registry, AES-encrypted document vault (with EICAR + optional ClamAV hook), transactional notification outbox (`notification_outbox`), and Spring AI `@Tool` + pgvector RAG are **Implemented**. Fine-grained `ROLE_MANAGER`/`ROLE_PARTNER` split, `/api/v1/public/**` versioning, JTE migration, S3 storage adapter, and full live email/WhatsApp provider webhooks remain **Target-State** enhancements.

---

## 1. Introduction

### 1.1 Purpose
This Software Requirements Specification (SRS) defines the complete functional, regulatory, security, performance, and interface requirements for upgrading the rough Node.js web prototype of **D Bhattarai & Co** into a production-grade, fast-loading, ICAI-compliant **Chartered Accountancy (CA) Firm Platform** implemented in **Java**.

### 1.2 Scope
The platform encompasses two tightly integrated planes:
1. **Public Institutional & Fiduciary Portal (Unauthenticated Edge):** High-speed SSR landing portal showcasing practice areas, leadership credentials, Guwahati & Naharlagun office status, interactive Indian Statutory Compliance Radar & Calendar, and validated consultation/callback intake.
2. **Authenticated CA Practice & Client Operations Core (Authenticated Zone):** Confidential client onboarding, KYC/tax-identifier management (PAN/GSTIN/TAN/CIN/LLPIN), consultation triage, engagement & statutory filing tracker, UDIN registry, encrypted document vault, and immutable audit logging.

### 1.3 Definitions & Domain Acronyms
| Term | Definition |
| :--- | :--- |
| **ICAI** | Institute of Chartered Accountants of India; statutory regulatory body governing CAs, Code of Ethics, and Peer Review. |
| **UDIN** | Unique Document Identification Number; 18-digit mandatory ICAI identifier for all certificates, tax audits, and financial reports. |
| **CBDT / CBIC / MCA V3** | Central Board of Direct Taxes (Income Tax), Central Board of Indirect Taxes & Customs (GST), Ministry of Corporate Affairs portal. |
| **Sec 44AB / Sec 44AA** | Income Tax Act 1961 provisions governing Tax Audit thresholds and mandatory 8-year maintenance of books/documents. |
| **DPDP Act 2023** | India's Digital Personal Data Protection Act governing consent, minimization, breach prevention, and retention of PII. |
| **IST** | Indian Standard Time (`Asia/Kolkata`, UTC+05:30). |

---

## 2. Overall Description

### 2.1 User Classes & Role-Based Access Control (RBAC)
| Role Code | User Class | Capabilities & Access Scope |
| :--- | :--- | :--- |
| `ROLE_PUBLIC` | Prospective Client / Visitor | View public pages, interact with Compliance Radar & Calendar, check office IST status, submit Consultation/Callback requests. **Zero access** to other clients' submissions or internal endpoints. |
| `ROLE_CLIENT` | Verified Client / Authorized Signatory | Authenticate via MFA; view assigned engagements, filing deadlines, invoices/status, and upload/download encrypted documents in own workspace only. |
| `ROLE_ASSOCIATE` | Audit / Tax Associate / Article Assistant | View assigned client workspaces, triage callback/consultation leads, update draft filing status, request missing client documents. Cannot delete audit logs or publish final UDIN sign-off. |
| `ROLE_MANAGER` | Senior CA / Engagement Manager | Manage team assignments, approve statutory calendar rules, review workpapers, mark engagements ready for partner sign-off. |
| `ROLE_PARTNER` | Managing Partner / Practicing FCA | Full practice oversight, final sign-off, UDIN registration/binding, staff RBAC management, audit log export, and regulatory compliance settings. |

### 2.2 Regulatory & Legal Constraints (Mandatory for Indian CA Firms)
1. **ICAI Code of Ethics (Advertisement & Solicitation Restrictions):** Public copy, metadata, structured data, and UI flows must present strictly factual professional information (pull-model only; no solicitation, unverified superiority claims, or client logos/testimonials). Mandatory ICAI disclaimer modal (`#legalNoticeDialog`) must remain accessible on every page.
2. **Client Confidentiality (ICAI Code of Ethics Sec 114 & IT Act Sec 43A):** All client identities, phone numbers, tax notices, PAN/GSTIN/TAN, and uploaded financial statements must be encrypted in transit (TLS 1.3) and at rest, and strictly isolated per tenant/engagement.
3. **Record Retention (Income Tax Act Sec 44AA & Companies Act Sec 128):** Audit workpapers, tax filings, UDIN mappings, and engagement audit trails must be retained for a minimum of **8 years** (or 10 years for ongoing assessment/litigation holds).
4. **CERT-In Cybersecurity Directions:** System, authentication, and API security logs must be synchronized via NTP to IST, retained tamper-evidently for at least **180 days**, and preserve actor, IP, user-agent, timestamp, and resource ID.
5. **DPDP Act 2023 Compliance:** Explicit purpose notice and consent capture before collecting PII on consultation/callback forms; minimal data collection; configurable data deletion/anonymization workflows for non-converted leads after retention expiry.

---

## 3. System Features & Functional Requirements

### 3.1 Public Institutional Portal & Design Fidelity (`FR-PORTAL`)
- **FR-01 (Modular SSR Rendering):** The server shall render the complete landing page server-side using the **"Sovereign Fiduciary"** design system (`DESIGN.md` tokens, light/dark/system `color-scheme` switcher, WCAG 2.2 AA contrast).
- **FR-02 (Self-Hosted Critical Assets):** Typography (`Inter`, `Playfair Display`) and iconography (SVG sprites or self-hosted Material Symbols WOFF2 subset) shall be served from first-party origin so blocked/offline networks never render raw icon ligature strings (`arrow_forward`, `verified_user`).
- **FR-03 (Canonical Firm Identity Synchronization):** All views, JSON-LD (`AccountingService`), and `/api/offices` responses shall pull firm contact email, phone, WhatsApp desk number, and office addresses from a single authoritative configuration/database source (eliminating the current `info@dbhattarai.co.in` vs `d.bhattarai@mail.ca.in` mismatch).
- **FR-04 (Interactive Navigation & Accessibility):** Swipeable `<dialog>` navigation drawer, exclusive `<details>` engagement ethos accordion, skip-to-content link, scrollspy navigation, and pauseable statutory ticker must remain keyboard-navigable and screen-reader accessible.

### 3.2 Statutory Compliance Radar & Tax Calendar Engine (`FR-COMP`)
- **FR-05 (Authoritative IST Timezone Engine):** All due-date, fiscal quarter, and urgency calculations must execute exclusively in `Asia/Kolkata` (`UTC+05:30`) regardless of host OS/container timezone.
- **FR-06 (Dynamic Indian Fiscal Year & Quarter):** Fiscal Year (`FY YYYY-YY`) and Quarter (`Q1: Apr-Jun`, `Q2: Jul-Sep`, `Q3: Oct-Dec`, `Q4: Jan-Mar`) shall compute dynamically from the active IST reference date (never hardcoded).
- **FR-07 (Rule Engine & Frequency Support):** Support statutory rule frequencies: `MONTHLY`, `QUARTERLY` (with custom tranche dates such as Advance Tax Jun 15 / Sep 15 / Dec 15 / Mar 15), `ANNUAL` (e.g., ITR Jul 31 / Oct 31, MCA AOC-4/MGT-7 Oct 31, GSTR-9 Dec 31), and `ONE_TIME_EXTENSION` (CBDT/CBIC due-date extension overrides).
- **FR-08 (Month-End & Leap-Year Safe Date Resolution):** Monthly/annual due dates (e.g., day `30`/`31` or Feb `29`) must clamp cleanly to the last day of target month without JavaScript-style date rollover bugs.
- **FR-09 (Calendar Grid Accuracy):** `/api/compliance/calendar` must validate `year` (2000–2100) and `month` (0–11 or 1–12 explicitly documented), reject invalid inputs with HTTP `400`, and render annual markers (such as MCA AOC-4/MGT-7) **only** in their applicable statutory month(s), not on the 30th/31st of every month.
- **FR-10 (Single Calculation Contract):** Backend API and UI state shall share a unified rule schema (`id`, `practiceAreaId`, `frequency`, `dueDay`, `dueMonth`, `tranches`, `penaltySummary`, `effectiveFrom`, `effectiveTo`) and holiday/extension awareness.

### 3.3 Consultation Booking & Priority Callback Intake (`FR-CONS`)
- **FR-11 (Strict Server-Side Schema & Allowlist Validation):**
  - Reject missing/malformed bodies with structured HTTP `400` JSON (`fieldErrors[]`).
  - Validate `clientName` (2–100 chars, stripped control chars, no `<` `>` HTML tags).
  - Validate `clientPhone` against strict E.164 / Indian phone digits rule (8–15 actual digits after stripping spaces/hyphens/parentheses; reject non-digit strings like `"--------"` or `"aaaaaaaa"`).
  - Validate `practiceAreaId`, `officeId`, and `modeId` strictly against canonical enum/reference tables shared with UI (`income_tax`, `gst`, `accounting`, `audit`, `company_llp`, `advisory`).
  - Strictly parse boolean `isPriority` (never treat `"false"` as `true`; public callers cannot force partner escalation without triage rules).
- **FR-12 (Collision-Free Cryptographic Reference IDs):** Booking IDs (`DBC-YYYY-XXXXXX`) and Callback IDs (`CB-YYYYMMDD-XXXXXX`) must be generated via CSPRNG (`SecureRandom`) or DB sequence + ULID/UUID, guaranteeing zero collisions under concurrent burst load.
- **FR-13 (Persistent Encrypted Storage & Lead Triage):** Bookings and callbacks shall persist to PostgreSQL with encrypted PII columns (`clientName`, `clientPhone`, `notes`), status lifecycle (`NEW -> ACKNOWLEDGED -> SCHEDULED -> CONVERTED / ARCHIVED`), and assigned office hub (`Guwahati` / `Naharlagun` / `Virtual`).
- **FR-14 (Honest Client Feedback & Offline Degradation):** Frontend form handlers must inspect HTTP status codes (`response.ok`); validation (`400`) or rate-limit (`429`) errors must display actionable inline field/banner errors instead of showing a fake confirmation screen. Offline fallback to `wa.me` deep link may trigger **only** on genuine network/gateway timeout, clearly labeled as *"Offline WhatsApp Draft (Not Logged on Server)"*.
- **FR-15 (Strict Privacy of Inquiries Endpoint):** Any listing or search of consultation/callback records (`/api/v1/admin/inquiries`) must require authenticated staff/partner credentials (`ROLE_ASSOCIATE+`) and return `401 Unauthorized` / `403 Forbidden` otherwise.

### 3.4 Regional Office Status & Chamber Management (`FR-OFF`)
- **FR-16 (IST Operating Schedule & Gazetted Holidays):** Determine `OPEN`, `CLOSING_SOON`, `CLOSED_AFTER_HOURS`, `CLOSED_SUNDAY`, or `CLOSED_HOLIDAY` accurately in IST, displaying exact next opening day/time (e.g., Saturday 19:30 IST -> *"Closed • Opens Monday 10:00 AM IST"* rather than *"Opens at 10:00 AM"*).
- **FR-17 (Safe Key Lookup):** Office lookups by slug must validate against `[a-z0-9-]+` and safely look up via `Map` / DB query (preventing prototype-key crashes like `/constructor`).

### 3.5 Authenticated CA Practice & Client Core (`FR-CA-CORE`)
- **FR-18 (Client & Entity Master):** Store legal entity metadata: Entity Name, Constitution (`Individual`, `HUF`, `Proprietorship`, `Partnership`, `LLP`, `Pvt Ltd`, `Section 8`, `Trust`), PAN (`[A-Z]{5}[0-9]{4}[A-Z]`), GSTIN (`15-char checksum`), TAN (`[A-Z]{4}[0-9]{5}[A-Z]`), CIN/LLPIN, State Jurisdiction (`Assam`, `Arunachal Pradesh`, etc.), and Authorized Signatory contacts.
- **FR-19 (Engagement & Statutory Filing Tracker):** Track recurring and ad-hoc client mandates (`ITR`, `GSTR-1/3B/9/9C`, `Tax Audit u/s 44AB`, `Statutory Audit`, `MCA AOC-4/MGT-7`, `CMA Project Report`) per Assessment/Financial Year with status (`NOT_STARTED`, `DOCS_PENDING`, `IN_PREP`, `PARTNER_REVIEW`, `FILED`, `ACKNOWLEDGED`).
- **FR-20 (UDIN Governance Registry):** Require and validate 18-digit ICAI UDIN (`YY + 6-digit Membership No + 10-char alphanumeric`) before closing any Audit/Assurance/Certification engagement, storing generation timestamp and signing partner membership number.
- **FR-21 (Confidential Document Vault):** Allow authenticated clients and CA staff to exchange financial statements, Form 26AS/AIS, GSTR-2B reconciliations, and tax notices (`Sec 143(2)`, `Sec 148`, `Sec 73/74`) with MIME/magic-byte verification, malware scanning, per-file AES encryption, and time-limited pre-signed download URLs.
- **FR-22 (WhatsApp / Email / SMS Notification Outbox):** Persist outbound confirmation messages and statutory reminder alerts using a transactional Outbox pattern (no lost alerts on third-party gateway outages).

---

## 4. Non-Functional Requirements (NFRs)

### 4.1 Performance & Fast Loading (`NFR-PERF`)
- **NFR-01 (First-Byte & Page Load Speed):**
  - SSR HTML TTFB (`GET /`): **≤ 50 ms** (p95) under 500 concurrent users; static/CDN-cached assets **≤ 20 ms**.
  - First Contentful Paint (FCP): **≤ 0.8 s** on 4G mobile; Largest Contentful Paint (LCP): **≤ 1.5 s**.
  - Total initial critical transfer size (HTML + CSS + JS + critical font/hero WebP): **≤ 350 KB** compressed (Brotli/Gzip).
- **NFR-02 (API Latency):** Read endpoints (`/api/v1/offices`, `/api/v1/compliance/*`) **≤ 25 ms** (p95) via in-memory Caffeine caching; write endpoints (`POST /book`) **≤ 120 ms** (p95).
- **NFR-03 (Concurrency & Throughput):** Sustain **≥ 2,000 req/sec** on public read endpoints using Java Virtual Threads (`Executors.newVirtualThreadPerTaskExecutor()`), non-blocking connection pooling (HikariCP), and zero thread starvation during tax filing peaks (July 31 / Sept 30 / Oct 31 / March 15–31).

### 4.2 Security & Privacy (`NFR-SEC`)
- **NFR-04 (OWASP ASVS Level 2 Compliance):**
  - Zero stack traces, framework banners (`X-Powered-By`, `Server`), or internal paths in HTTP responses (`ProblemDetail` RFC 9457 JSON errors only).
  - Strict HTTP Security Headers: `Content-Security-Policy` (nonce-based scripts, no `unsafe-inline` scripts), `Strict-Transport-Security` (`max-age=63072000; includeSubDomains; preload`), `X-Frame-Options: DENY` (or `SAMEORIGIN`), `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin`, `Permissions-Policy`.
  - Strict CORS allowlist (`https://dbhattarai.co.in` and configured origins only; never `*` on authenticated or PII endpoints).
  - CSRF protection (`SameSite=Strict` + CSRF token) for browser-session mutations; stateless Bearer JWT with short TTL (15m) + rotating HttpOnly Refresh Tokens for portal/API clients.
- **NFR-05 (Rate Limiting & Bot Abuse Prevention):** Token-bucket rate limiting (`429 Too Many Requests`) per IP + fingerprint: e.g., max `5` booking/callback submissions per 10 minutes per IP; progressive backoff + optional Turnstile/challenge on abuse.
- **NFR-06 (Cryptographic Protection of Financial PII):** TLS 1.3 in transit; AES-256-GCM field-level encryption (with key rotation via KMS/Vault) for PAN, Aadhaar-linked refs, phone numbers, and free-text tax notice descriptions; Argon2id password hashing; mandatory TOTP/WebAuthn MFA for CA Partners and Staff.
- **NFR-07 (Immutable Audit Trail):** Append-only `audit_events` ledger logging every read/export/modification of client PII, documents, bookings, and UDIN records (who, when in IST, IP, action, before/after state hash).

### 4.3 Reliability, Maintainability & Accessibility (`NFR-REL`, `NFR-A11Y`)
- **NFR-08 (Availability & Recovery):** 99.9% uptime SLA; graceful shutdown draining active requests; RPO ≤ 15 min (continuous PostgreSQL WAL archiving), RTO ≤ 30 min.
- **NFR-09 (Accessibility):** Strict WCAG 2.2 Level AA compliance across all forms, modals, calendar grids, and contrast ratios in Light, Dark, and Forced-Colors modes.
- **NFR-10 (Observability):** OpenTelemetry traces, Micrometer Prometheus metrics (`/actuator/health`, `/actuator/prometheus` restricted to internal network), and PII-redacted structured JSON logs.

---

## 5. Edge-Case Defect Traceability Matrix

| Prototype Failure (`tests/edge-cases.test.js`) | Governing Requirement | Target Resolution in Java System |
| :--- | :--- | :--- |
| `1.5`, `1.6`, `1.7`, `1.8` (HTML stack traces / missing JSON 404/400/413) | `NFR-04` | `@RestControllerAdvice` returning RFC 9457 `ProblemDetail` JSON; custom servlet error handler; zero stack trace serialization. |
| `1.9`, `1.10` (Missing CSP/HSTS, `X-Powered-By`, CORS `*`) | `NFR-04` | Spring Security `SecurityFilterChain` headers DSL + explicit `CorsConfigurationSource` allowlist + disabled server banner. |
| `2.4` (UTC server TZ shifts IST due date) | `FR-05` | Immutable `ZoneId.of("Asia/Kolkata")` clock injected as Spring Bean (`Clock`). |
| `2.5`, `2.6`, `2.9` (Invalid `refDate`/calendar `NaN` crashes) | `FR-09`, `FR-11` | Spring `@DateTimeFormat(iso = DATE)` + `@Min`/`@Max` Bean Validation returning HTTP `400`. |
| `2.7`, `2.10` (Hardcoded FY, MCA marked every month) | `FR-06`, `FR-09` | Database-driven statutory rules + `IndianFiscalYear` value object + exact month/tranche matching. |
| `3.3`, `3.5`, `3.6`, `3.7`, `3.8` (Undefined body crash, fake phone accepted, unlisted enums, `"false"`->`true`, ID collisions) | `FR-11`, `FR-12` | Typed Java `record` DTOs, Jakarta `@Pattern` with digit-count check, Java `enum` deserialization, `SecureRandom` + DB sequence IDs. |
| `3.9` (Unauthenticated PII leak at `/inquiries`) | `FR-15`, `NFR-04` | Admin endpoint moved under `/api/v1/admin/**` guarded by `@PreAuthorize("hasAnyRole('ASSOCIATE','MANAGER','PARTNER')")` + MFA. |
| `4.2` (Prototype key crash `/constructor`) | `FR-17` | Java `Map<OfficeCode, OfficeEntity>` / Spring Data JPA repository lookup (impossible to collide with `Object` methods). |
| `5.3`, `5.4`, `5.5` (Email/label divergence, UI ignoring 4xx/5xx) | `FR-03`, `FR-10`, `FR-14` | Server-rendered canonical config/enums into JTE templates + OpenAPI DTOs + strict JS `if (!response.ok)` error display. |
