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

## System Architecture & Traditional Data Flow Diagrams (DFD)

### Figure 1: System Architecture

```mermaid
flowchart TB
    subgraph CLIENT_LAYER["Client & Browser Presentation Layer"]
        PUB_UI["Public Institutional UI — Thymeleaf SSR (index.html + 14 fragments) + app/compliance/consultation/drawer.js"]
        PORTAL_UI["Authenticated Firm & Client Portal — Thymeleaf (login, mfa, mfa-recovery, change-password, dashboard) + portal.js"]
        STATIC_ASSETS["Zero-CDN Self-Hosted Assets — Layered CSS (styles.css, portal.css, fonts.css) + WOFF2 Fonts + WebP"]
    end

    subgraph EDGE_LAYER["Edge & Transport Layer"]
        EDGE_PROXY["Nginx 1.27 Reverse Proxy (TLS 1.2/1.3, HTTP/2, POST limit_req 10r/m, Cloudflare Real-IP) / Render TLS Edge"]
    end

    subgraph SEC_CHAIN["Spring Security 7 & Servlet Filter Pipeline (com.dbhattarai.firm.security & publicsite.filter)"]
        F_CSP["CspNonceFilter & Hardened Headers (128-bit Script Nonce, HSTS, Referrer-Policy, Permissions-Policy)"]
        F_PUB_RL["PayloadSizeLimitFilter (64 KB Cap) & PublicPostRateLimitFilter (Per-IP Token Bucket)"]
        F_AUTH_RL["AuthRateLimitFilter (Reserve-and-Refund User+IP & IP Buckets + Distributed Guessing Delay)"]
        F_AUTHZ["CookieCsrfTokenRepository (SameSite=Strict) + Argon2id DelegatingPasswordEncoder + RBAC Guard"]
        F_MFA["MfaEnforcementFilter (RFC 6238 TOTP + ZXing QR + 10 Peppered Recovery Codes + Session Version Check)"]
    end

    subgraph APP_CORE["Java 25 LTS + Spring Boot 4.2 Modular Monolith (Virtual Threads)"]
        MOD_PUB["publicsite — LandingController, HealthController, ComplianceService (IST), OfficeService, ConsultationService"]
        MOD_AI["ai — AdvisoryAssistantController, PublicAdvisoryTools (@Tool), StatutoryRagService + DeterministicEmbeddingService"]
        MOD_PORTAL["portal — PortalController, TaskController/Service (Open Pool & Role DTOs), UserController/Service, SystemStatusService"]
        MOD_PRACTICE["practice — PracticeController/Service (KYC, Engagements, 18-Digit ICAI UDIN), ClientPortalController, DocumentVaultService, MalwareScanner, NotificationOutboxService"]
        MOD_BILLING["billing — InvoiceController, InvoiceService (BigDecimal 18% GST), InvoiceExportService (Apache POI XLSX / Commons CSV)"]
        MOD_SHARED["Shared Crypto, Audit & CLI Ops — PiiCryptoService (Versioned AES-256-GCM + HMAC-SHA256), AuditService/Controller, ProductionSafetyValidator, KeyRotationRunner, RestoreDrillCliRunner"]
    end

    subgraph INFRA_LAYER["Persistence, Encrypted Storage & External Services"]
        PG_DB[("PostgreSQL 17 + pgvector (Flyway V1-V7, ddl-auto=validate, HikariCP)")]
        VAULT_FS[("Encrypted Document Vault (/var/lib/ca-firm/vault/*.enc — AES-256-GCM, 8-Yr Sec 44AA)")]
        CLAMAV_SVC["ClamAV clamd Daemon (Optional TCP :3310 zINSTREAM / zPING)"]
        EXT_OPS["External Channels & DR Tooling (WhatsApp wa.me, Firm Email, age + rclone Backup/Restore)"]
    end

    PUB_UI --> STATIC_ASSETS
    PORTAL_UI --> STATIC_ASSETS
    PUB_UI -->|"HTTPS GET / & Public REST"| EDGE_PROXY
    PORTAL_UI -->|"HTTPS Session + XSRF-TOKEN"| EDGE_PROXY

    EDGE_PROXY --> F_CSP
    F_CSP --> F_PUB_RL
    F_PUB_RL --> F_AUTH_RL
    F_AUTH_RL --> F_AUTHZ
    F_AUTHZ --> F_MFA

    F_MFA -->|"PermitAll Routes"| MOD_PUB
    F_MFA -->|"PermitAll /api/assistant/**"| MOD_AI
    F_MFA -->|"ROLE_ADMIN / ROLE_EMPLOYEE"| MOD_PORTAL
    F_MFA -->|"ROLE_ADMIN / ROLE_EMPLOYEE / ROLE_CLIENT"| MOD_PRACTICE
    F_MFA -->|"ROLE_ADMIN"| MOD_BILLING

    MOD_AI -->|"Read-Only Public @Tool Calls"| MOD_PUB
    MOD_PUB --> MOD_SHARED
    MOD_PORTAL --> MOD_SHARED
    MOD_PRACTICE --> MOD_SHARED
    MOD_BILLING --> MOD_SHARED

    MOD_PUB -->|"JPA / JDBC"| PG_DB
    MOD_AI -->|"pgvector <=> / Cosine Fallback"| PG_DB
    MOD_PORTAL -->|"JPA / JDBC"| PG_DB
    MOD_PRACTICE -->|"JPA"| PG_DB
    MOD_BILLING -->|"JPA"| PG_DB
    MOD_SHARED -->|"Encrypted PII + audit_events"| PG_DB

    MOD_PRACTICE -->|"Versioned AES-256-GCM Blobs"| VAULT_FS
    MOD_PRACTICE -.->|"TCP :3310 Stream Scan"| CLAMAV_SVC
    MOD_PRACTICE -->|"Outbox Dispatch & Deep Links"| EXT_OPS
    PG_DB -.->|"deploy/backup.sh & restore.sh"| EXT_OPS
    VAULT_FS -.->|"deploy/backup.sh & restore.sh"| EXT_OPS
```

---

### Traditional Data Flow Diagrams (Depth 1 – Depth 3: Level 0, Level 1 & Level 2)

> **DFD Notation Legend:** `[External Entity]` Terminator · `(["X.Y Numbered Process"])` Data Transformation Process · `[("Dn: Data Store")]` Persistent Store · `-->|"Data Noun"|` Data in Motion

#### Figure 2: DFD Level 0 — Context Diagram (Depth 1)

```mermaid
flowchart LR
    E_VISITOR["Public Visitor / Prospective Client"]
    E_CLIENT["Verified Client (ROLE_CLIENT)"]
    E_STAFF["Associate / Article Staff (ROLE_EMPLOYEE)"]
    E_ADMIN["Managing Partner / Admin (ROLE_ADMIN)"]
    E_CLAMAV["ClamAV clamd Scanner"]
    E_EXT["Notification & Offsite Backup Channels"]

    P0(("0.0 D Bhattarai & Co Web, Compliance & CA Practice Platform"))

    E_VISITOR -->|"Compliance/Office Queries, RAG Questions, Booking & Callback Requests"| P0
    P0 -->|"IST Deadlines, Chamber Status, Grounded Statutory Answers, Booking Ref & WhatsApp URL"| E_VISITOR

    E_CLIENT -->|"Credentials + TOTP/Recovery Code, Client Document Uploads"| P0
    P0 -->|"Own Engagements, ICAI UDINs, GST Invoices & Decrypted Vault Documents"| E_CLIENT

    E_STAFF -->|"Credentials + TOTP, Open-Pool Claim/Release, Task/Engagement Updates, Workpaper Uploads"| P0
    P0 -->|"Fee-Redacted Tasks (EmployeeTaskDto), Assigned Engagements & Decrypted Workpapers"| E_STAFF

    E_ADMIN -->|"Credentials + TOTP, Client KYC, Staff/Task Ops, UDIN Sign-Off, Invoice & Outbox Commands"| P0
    P0 -->|"Decrypted Inquiries, Full Tasks, XLSX/CSV Invoices, CERT-In Audit CSV & System Status"| E_ADMIN

    P0 -->|"Raw File Stream (zINSTREAM / zPING)"| E_CLAMAV
    E_CLAMAV -->|"Scan Verdict (OK / FOUND / PONG)"| P0

    P0 -->|"WhatsApp/Email Alerts & age-Encrypted PG/Vault Archives"| E_EXT
```

#### Figure 3: DFD Level 1 — System Data Flow Diagram (Depth 2)

```mermaid
flowchart TB
    E_VISITOR["Public Visitor / Prospective Client"]
    E_CLIENT["Verified Client (ROLE_CLIENT)"]
    E_STAFF["Associate / Staff (ROLE_EMPLOYEE)"]
    E_ADMIN["Managing Partner / Admin (ROLE_ADMIN)"]
    E_CLAMAV["ClamAV clamd Scanner"]
    E_EXT["Notification & Offsite Channels"]

    P1(["1.0 Public Compliance, Chamber & AI Statutory RAG"])
    P2(["2.0 Consultation & Quick-Callback Intake"])
    P3(["3.0 Identity, TOTP MFA, RBAC & Session Governance"])
    P4(["4.0 Client KYC, Open Work Pool & Task Management"])
    P5(["5.0 CA Practice Mandates, ICAI UDIN & Document Vault"])
    P6(["6.0 GST Billing, Outbox Dispatch & Audit Governance"])

    D1[("D1: users & mfa_recovery_codes")]
    D2[("D2: compliance_rules")]
    D3[("D3: statutory_knowledge_chunks")]
    D4[("D4: consultations & quick_callbacks")]
    D5[("D5: clients")]
    D6[("D6: tasks")]
    D7[("D7: engagements & udin_records")]
    D8[("D8: vault_documents & Encrypted Vault FS")]
    D9[("D9: invoices")]
    D10[("D10: notification_outbox")]
    D11[("D11: audit_events")]

    E_VISITOR -->|"Calendar/Office Query & Statutory Question"| P1
    D2 -->|"Statutory Rules & Tranches"| P1
    D3 -->|"Embedded Statutory Chunks"| P1
    P1 -->|"IST Deadlines, Chamber Status & RAG Response"| E_VISITOR

    E_VISITOR -->|"Booking / Quick-Callback Payload"| P2
    P2 -->|"Encrypted Lead PII + phone_hmac"| D4
    P2 -->|"Queued Consultation / Callback Alert"| D10
    P2 -->|"Booking Ref + WhatsApp URL"| E_VISITOR
    D4 -->|"Decrypted Recent Leads"| P2
    P2 -->|"Inquiries Triage Feed"| E_ADMIN
    P2 -->|"INQUIRIES_VIEWED Event"| D11

    E_ADMIN -->|"Login, MFA, Password & Staff Commands"| P3
    E_STAFF -->|"Login, MFA & Password Change"| P3
    E_CLIENT -->|"Login, MFA & Password Change"| P3
    D1 -->|"Argon2id Hash, TOTP Secret, Recovery Hashes & Session Version"| P3
    P3 -->|"Updated User Credentials, MFA State & Session Version"| D1
    P3 -->|"Security Alert (Repeated Failed Logins)"| D10
    P3 -->|"Auth, MFA & User Lifecycle Events"| D11
    P3 -->|"Verified RBAC Principal"| P4
    P3 -->|"Verified RBAC Principal"| P5
    P3 -->|"Verified Admin Principal"| P6

    E_ADMIN -->|"Client KYC, Create Task & Assign Staff"| P4
    E_STAFF -->|"Claim/Release Open Task & Status Update"| P4
    D5 -->|"Decrypted Client KYC Records"| P4
    P4 -->|"Encrypted KYC + pan_hmac / phone_hmac"| D5
    D6 -->|"Assigned & Open-Pool Task Rows"| P4
    P4 -->|"Updated Task Assignee & Status"| D6
    P4 -->|"Non-PII Task Assignment Alert"| D10
    P4 -->|"Client & Task Audit Events"| D11
    P4 -->|"AdminTaskDto / ClientDto"| E_ADMIN
    P4 -->|"Fee-Redacted EmployeeTaskDto"| E_STAFF

    E_ADMIN -->|"Create Engagement, Register UDIN & Vault Ops"| P5
    E_STAFF -->|"Engagement Status & Assigned Vault Ops"| P5
    E_CLIENT -->|"Self-Service Workspace & Client Vault Ops"| P5
    D5 -->|"Client Master Reference"| P5
    D1 -->|"User-to-Client Owner Link"| P5
    D9 -->|"Client Invoice Records"| P5
    D7 -->|"Engagement & Active 18-Digit UDIN Rows"| P5
    P5 -->|"New/Updated Engagement & UDIN Records"| D7
    P5 -->|"File Bytes for Virus Check"| E_CLAMAV
    E_CLAMAV -->|"Clean / Infected Verdict"| P5
    D8 -->|"Stored Vault Metadata & .enc Ciphertext"| P5
    P5 -->|"New Vault Metadata + AES-256-GCM .enc Blob"| D8
    P5 -->|"UDIN, Engagement & Vault Audit Events"| D11
    P5 -->|"Engagements, UDINs & Decrypted Files"| E_ADMIN
    P5 -->|"Assigned Engagements & Decrypted Files"| E_STAFF
    P5 -->|"My Engagements, My Invoices & My Documents"| E_CLIENT

    E_ADMIN -->|"Create Invoice, Export XLSX/CSV, Dispatch Outbox & Status Check"| P6
    D9 -->|"Stored GST Invoice Rows"| P6
    P6 -->|"New GST Invoice (Subtotal, 18% GST, Total)"| D9
    P6 -->|"Task Billing Status + Invoice Number"| D6
    D10 -->|"Pending Outbox Rows"| P6
    P6 -->|"Dispatched Outbox Status (SENT)"| D10
    D11 -->|"Immutable Audit Rows"| P6
    P6 -->|"Billing, Export & Outbox Audit Events"| D11
    P6 -->|"Dispatched WhatsApp / Email Notifications"| E_EXT
    P6 -->|"XLSX/CSV Invoices, Audit CSV & System Status"| E_ADMIN
```

#### Figure 4: DFD Level 2 — Public Compliance, AI RAG & Consultation Intake (`1.x` & `2.x`, Depth 3)

```mermaid
flowchart LR
    E_VISITOR["Public Visitor / Prospective Client"]
    E_ADMIN["Managing Partner / Admin (ROLE_ADMIN)"]

    P1_1(["1.1 Compute IST Deadlines, Radar & Monthly Calendar"])
    P1_2(["1.2 Evaluate Guwahati & Naharlagun IST Chamber Status"])
    P1_3(["1.3 Embed Query & Retrieve Grounded Statutory Guidance"])

    P2_1(["2.1 Enforce 64KB Cap, IP Rate Limit & Input Sanitization"])
    P2_2(["2.2 Encrypt Lead PII, Build WhatsApp Link & Queue Outbox"])
    P2_3(["2.3 Decrypt Recent Inquiries & Record Admin Audit"])

    D2[("D2: compliance_rules")]
    D3[("D3: statutory_knowledge_chunks")]
    D4[("D4: consultations & quick_callbacks")]
    D10[("D10: notification_outbox")]
    D11[("D11: audit_events")]

    E_VISITOR -->|"refDate / year / month Params"| P1_1
    D2 -->|"Rule Definitions & Quarterly Tranches"| P1_1
    P1_1 -->|"Urgency Radar, Fiscal Year & Calendar DTOs"| E_VISITOR

    E_VISITOR -->|"Office List / Slug Status Request"| P1_2
    P1_2 -->|"Live IST Open/Closed Badge & Chamber Metadata"| E_VISITOR

    E_VISITOR -->|"Search Query (q) / Advisory Question"| P1_3
    D3 -->|"128-d Vector / JSON Embeddings & Statutory Text"| P1_3
    P1_3 -->|"Top Ranked Chunks + ICAI Ethics Disclaimer"| E_VISITOR

    E_VISITOR -->|"POST /book or /quick-callback JSON"| P2_1
    P2_1 -->|"Validated & Sanitized Lead DTO"| P2_2
    P2_2 -->|"AES-256-GCM Ciphertext + phone_hmac"| D4
    P2_2 -->|"PENDING WHATSAPP / EMAIL Alert"| D10
    P2_2 -->|"201 Created (DBC-YYYY-XXXX / CB-ID + wa.me URL)"| E_VISITOR

    E_ADMIN -->|"GET /api/consultations/inquiries"| P2_3
    D4 -->|"Top 10 Encrypted Bookings & Callbacks"| P2_3
    P2_3 -->|"INQUIRIES_VIEWED Audit Entry"| D11
    P2_3 -->|"Decrypted Bookings, Callbacks & Counts"| E_ADMIN
```

#### Figure 5: DFD Level 2 — Identity, TOTP MFA, Recovery & Session Governance (`3.x`, Depth 3)

```mermaid
flowchart TB
    E_USER["Portal Actor (Admin / Employee / Client)"]
    E_ADMIN["Managing Partner / Admin (ROLE_ADMIN)"]

    P3_1(["3.1 Reserve-and-Refund Auth Rate Limit & Global Delay"])
    P3_2(["3.2 Verify Argon2id Password & Initialize MFA-Pending Session"])
    P3_3(["3.3 Enroll / Verify RFC 6238 TOTP & Peppered Recovery Codes"])
    P3_4(["3.4 Enforce MFA Gate, Forced Password Rotation & Session Version"])
    P3_5(["3.5 Manage Staff Accounts, Password/MFA Resets & Revocation"])

    D1[("D1: users & mfa_recovery_codes")]
    D10[("D10: notification_outbox")]
    D11[("D11: audit_events")]

    E_USER -->|"POST /portal/login or /portal/mfa"| P3_1
    P3_1 -->|"Repeated Username Failure Alert"| D10
    P3_1 -->|"AUTH_RATE_LIMITED Event"| D11
    P3_1 -->|"Permitted Auth Request"| P3_2
    P3_1 -->|"Permitted MFA Submission"| P3_3

    D1 -->|"User Record, Argon2id Hash & Temp-Password Expiry"| P3_2
    P3_2 -->|"Refund Bucket on Success / Consume on Failure"| P3_1
    P3_2 -->|"LOGIN_SUCCESS / LOGIN_FAILURE Event"| D11
    P3_2 -->|"MFA_PENDING Session Redirect"| E_USER

    E_USER -->|"6-Digit TOTP or Single-Use Recovery Code"| P3_3
    D1 -->|"Encrypted TOTP Secret & Unused Recovery Code Hashes"| P3_3
    P3_3 -->|"Activated TOTP Secret & Consumed/Replaced Recovery Hashes"| D1
    P3_3 -->|"MFA_ENABLED / MFA_VERIFIED / MFA_RECOVERY_CODE_USED"| D11
    P3_3 -->|"Offline QR Data URI, 10 One-Time Codes & MFA_VERIFIED Session"| E_USER

    E_USER -->|"Authenticated /portal/** or /api/** Request + New Password"| P3_4
    D1 -->|"enabled Flag, must_change_password & session_version"| P3_4
    P3_4 -->|"Rotated Argon2id Password & Cleared must_change_password"| D1
    P3_4 -->|"PASSWORD_CHANGED Audit Event"| D11
    P3_4 -->|"Authorized Request or Forced Redirect / 401 Revocation"| E_USER

    E_ADMIN -->|"Create Staff, Toggle Enabled, Reset Password/MFA"| P3_5
    D1 -->|"Existing Staff User State"| P3_5
    P3_5 -->|"Updated User Row, Incremented session_version & Cleared Recovery Codes"| D1
    P3_5 -->|"USER_CREATED / USER_DISABLED / MFA_RESET Events"| D11
    P3_5 -->|"Updated StaffUserDto"| E_ADMIN
```

#### Figure 6: DFD Level 2 — CA Practice Mandates, ICAI UDIN & Encrypted Document Vault (`5.x`, Depth 3)

```mermaid
flowchart TB
    E_ADMIN["Managing Partner / Admin (ROLE_ADMIN)"]
    E_STAFF["Associate / Staff (ROLE_EMPLOYEE)"]
    E_CLIENT["Verified Client (ROLE_CLIENT)"]
    E_CLAMAV["ClamAV clamd Scanner"]

    P5_1(["5.1 Create & Track Statutory Engagements (UDIN Gate on Audit Close)"])
    P5_2(["5.2 Validate Format & Register 18-Digit ICAI UDIN"])
    P5_3(["5.3 Validate MIME, Magic Signature, Filename & Malware Scan"])
    P5_4(["5.4 Encrypt/Decrypt AES-256-GCM Vault Blobs & Enforce RBAC / 8-Yr Retention"])
    P5_5(["5.5 Resolve Client Owner Identity & Project Self-Service Portal"])

    D1[("D1: users")]
    D5[("D5: clients")]
    D7[("D7: engagements & udin_records")]
    D8[("D8: vault_documents & Encrypted Vault FS")]
    D9[("D9: invoices")]
    D11[("D11: audit_events")]

    E_ADMIN -->|"Create Engagement & Status Patch"| P5_1
    E_STAFF -->|"Assigned Engagement Status Patch"| P5_1
    D5 -->|"Client Entity"| P5_1
    D1 -->|"Assignee & Partner Users"| P5_1
    D7 -->|"Current Engagement & Active UDIN Check"| P5_1
    P5_1 -->|"Persisted Engagement Lifecycle State"| D7
    P5_1 -->|"ENGAGEMENT_CREATED / STATUS_UPDATED"| D11
    P5_1 -->|"EngagementDto"| E_ADMIN
    P5_1 -->|"Assigned EngagementDto"| E_STAFF

    E_ADMIN -->|"POST /api/portal/udin (18-Char UDIN + Membership No)"| P5_2
    D7 -->|"Target Engagement & Duplicate UDIN Check"| P5_2
    P5_2 -->|"Unique Signed UDIN Record"| D7
    P5_2 -->|"UDIN_REGISTERED Audit Event"| D11
    P5_2 -->|"Signed UdinDto"| E_ADMIN

    E_ADMIN -->|"Multipart File Upload"| P5_3
    E_STAFF -->|"Assigned Engagement File Upload"| P5_3
    E_CLIENT -->|"Client Self-Service File Upload"| P5_3
    P5_3 -->|"zINSTREAM Chunks"| E_CLAMAV
    E_CLAMAV -->|"OK / FOUND Reply"| P5_3
    P5_3 -->|"Verified Sanitized Bytes + SHA-256"| P5_4

    E_ADMIN -->|"List / Download Vault Document"| P5_4
    E_STAFF -->|"List / Download Assigned Document"| P5_4
    D7 -->|"Engagement Assignee Check"| P5_4
    D8 -->|"Vault Metadata & Encrypted UUID.enc Blob"| P5_4
    P5_4 -->|"Vault Metadata (Sec 44AA +8 Yr) & Encrypted UUID.enc Blob"| D8
    P5_4 -->|"DOCUMENT_UPLOADED / DOWNLOADED Events"| D11
    P5_4 -->|"VaultDocumentDto / Decrypted File Bytes"| E_ADMIN
    P5_4 -->|"Assigned VaultDocumentDto / Decrypted File Bytes"| E_STAFF

    E_CLIENT -->|"GET /api/portal/my/{engagements,invoices,documents}"| P5_5
    D1 -->|"Authenticated user.client_id"| P5_5
    D7 -->|"Client Engagements & Active UDINs"| P5_5
    D9 -->|"Client GST Invoices"| P5_5
    P5_5 -->|"Owner-Scoped Vault List / Download Request"| P5_4
    P5_4 -->|"Owner-Verified Vault DTOs & Decrypted Bytes"| P5_5
    P5_5 -->|"Client-Scoped Engagements, Invoices & Decrypted Files"| E_CLIENT
```

#### Figure 7: DFD Level 2 — Client KYC, Open Work Pool, GST Billing & Operational Governance (`4.x` & `6.x`, Depth 3)

```mermaid
flowchart TB
    E_ADMIN["Managing Partner / Admin (ROLE_ADMIN)"]
    E_STAFF["Associate / Staff (ROLE_EMPLOYEE)"]
    E_EXT["Notification Channels (WhatsApp / Firm Email)"]

    P4_1(["4.1 Onboard Client & Update Encrypted KYC + Blind Indexes"])
    P4_2(["4.2 Create, Assign & Project Role-Scoped Tasks"])
    P4_3(["4.3 Atomically Claim, Release & Update Open-Pool Tasks"])

    P6_1(["6.1 Calculate BigDecimal 18% GST Invoice & Link Billed Task"])
    P6_2(["6.2 Generate POI XLSX / CSV Invoice & CERT-In Audit Exports"])
    P6_3(["6.3 Dispatch Outbox, Probe System Health & Rotate AES Keys"])

    D1[("D1: users")]
    D4[("D4: consultations & quick_callbacks")]
    D5[("D5: clients")]
    D6[("D6: tasks")]
    D8[("D8: vault_documents & Encrypted Vault FS")]
    D9[("D9: invoices")]
    D10[("D10: notification_outbox")]
    D11[("D11: audit_events")]

    E_ADMIN -->|"Create Client / Patch PAN, GSTIN, TAN, CIN"| P4_1
    D5 -->|"Existing Client Record & Duplicate PAN Check"| P4_1
    P4_1 -->|"AES-256-GCM KYC Fields + pan_hmac & phone_hmac"| D5
    P4_1 -->|"CLIENT_CREATED / KYC_UPDATED Events"| D11
    P4_1 -->|"Decrypted ClientDto"| E_ADMIN

    E_ADMIN -->|"Create Task (Assigned or Unassigned) & Reassign"| P4_2
    D5 -->|"Client Reference"| P4_2
    D1 -->|"Staff Assignee Reference"| P4_2
    D6 -->|"Current Task Portfolio"| P4_2
    P4_2 -->|"New/Reassigned Task Rows (Amount, Billing Status)"| D6
    P4_2 -->|"Non-PII INTERNAL Task Alert"| D10
    P4_2 -->|"TASK_CREATED / ASSIGNEE_UPDATED Events"| D11
    P4_2 -->|"Full AdminTaskDto"| E_ADMIN
    P4_2 -->|"Fee-Redacted EmployeeTaskDto"| E_STAFF

    E_STAFF -->|"POST /claim, POST /release & PATCH /status"| P4_3
    D6 -->|"Unassigned Open-Pool / Staff-Assigned Task"| P4_3
    P4_3 -->|"Claimed/Released Assignee & Updated TaskStatus"| D6
    P4_3 -->|"TASK_CLAIMED / RELEASED / STATUS_UPDATED"| D11
    P4_3 -->|"Updated EmployeeTaskDto"| E_STAFF

    E_ADMIN -->|"POST /api/billing/invoices"| P6_1
    D9 -->|"Invoice Number Uniqueness Check"| P6_1
    P6_1 -->|"Exact BigDecimal Subtotal, 18% GST & Total"| D9
    P6_1 -->|"Mark Task BILLED + Invoice Number"| D6
    P6_1 -->|"INVOICE_CREATED Audit Event"| D11
    P6_1 -->|"InvoiceDto"| E_ADMIN

    E_ADMIN -->|"GET /export-xlsx, /export-csv & /audit-events/export"| P6_2
    D9 -->|"Invoice Records"| P6_2
    D11 -->|"Date-Filtered Audit Ledger Rows"| P6_2
    P6_2 -->|"INVOICE_EXPORTED Audit Event"| D11
    P6_2 -->|"Binary .xlsx / UTF-8 .csv Attachment"| E_ADMIN

    E_ADMIN -->|"POST /outbox/dispatch, GET /system-status & CLI --app.rotate-keys"| P6_3
    D10 -->|"Pending Outbox Backlog"| P6_3
    P6_3 -->|"Sent Outbox Entries"| D10
    D1 -->|"v1 Encrypted TOTP Secrets"| P6_3
    P6_3 -->|"v2 Re-encrypted TOTP Secrets"| D1
    D4 -->|"v1 Encrypted Lead PII"| P6_3
    P6_3 -->|"v2 Re-encrypted Lead PII"| D4
    D5 -->|"v1 Encrypted Client KYC"| P6_3
    P6_3 -->|"v2 Re-encrypted Client KYC"| D5
    D8 -->|"v1 Encrypted Vault Blobs"| P6_3
    P6_3 -->|"v2 Re-encrypted Vault Blobs & Probe Check"| D8
    P6_3 -->|"Dispatched Alerts"| E_EXT
    P6_3 -->|"OUTBOX_DISPATCHED / KEY_ROTATION Events"| D11
    P6_3 -->|"SystemStatusDto & Dispatch Summary"| E_ADMIN
```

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
