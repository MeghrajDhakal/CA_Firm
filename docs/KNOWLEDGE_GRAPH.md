# Codebase & CA Firm Domain Knowledge Graph

**Status:** Reflects the migrated **Java 25 + Spring Boot 4.2 Modular Monolith** in `com.dbhattarai.firm.*` (the legacy Node.js/Express/EJS prototype graph from `archive/legacy-express-v1` is preserved below alongside the active Java architecture).

---

## 1. Active Java Modular Monolith Knowledge Graph

```mermaid
flowchart TB
    subgraph Client["Browser Client (Thymeleaf SSR + Self-Hosted Fonts + Vanilla JS)"]
        UI_HTML["Rendered HTML<br/>(src/main/resources/templates/*.html)"]
        JS_APP["js/{drawer,compliance,consultation,app}.js"]
        CSS["css/{styles.css,fonts.css} + fonts/*.woff2"]
    end

    subgraph SecurityLayer["Spring Security 7 Filter Chain (com.dbhattarai.firm.security)"]
        CSP["CspNonceFilter (nonce script-src, self-hosted fonts)"]
        RL["PublicPostRateLimitFilter (429 per IP)"]
        CSRF["CSRF Token Guard + SameSite=Strict Session"]
        MFA["Argon2id + MfaEnforcementFilter (RFC 6238 TOTP)"]
        AUDIT["AuditService (audit_events) + PiiCryptoService (AES-256-GCM)"]
    end

    subgraph Modules["Spring Boot 4.2 Modular Packages"]
        PUB["publicsite (ComplianceService, OfficeService, ConsultationService)"]
        PORTAL["portal (TaskService: AdminTaskDto / EmployeeTaskDto)"]
        PRAC["practice (PracticeService: Engagements, UDIN; DocumentVaultService)"]
        BILL["billing (InvoiceService, InvoiceExportService: POI XLSX / CSV)"]
        AI["ai (PublicAdvisoryTools @Tool + StatutoryRagService pgvector)"]
    end

    PG[("PostgreSQL 17 + pgvector + Flyway V1..V3")]

    UI_HTML --> CSS & JS_APP
    JS_APP -->|Public APIs| SecurityLayer --> PUB & AI
    UI_HTML -->|Session + CSRF + MFA| SecurityLayer --> PORTAL & PRAC & BILL
    PUB & PORTAL & PRAC & BILL & AI --> PG
```

---

## 2. Historical Legacy Prototype Graph (`archive/legacy-express-v1`, Retired)

*(Retained for audit traceability of the original Node.js/Express/EJS prototype bottlenecks.)*

```mermaid
flowchart TB
    subgraph Client["Browser Client (HTML + Layered CSS + Vanilla JS)"]
        UI_HTML["Rendered HTML<br/>(src/views/index.ejs + 15 partials)"]
        JS_DRAWER["drawer.js<br/>Swipe Drawer, Theme, Legal Modal"]
        JS_COMP["compliance.js<br/>IST Clock, Calendar, Radar, Filter"]
        JS_CONS["consultation.js<br/>:user-invalid ARIA, WhatsApp URL"]
        JS_APP["app.js<br/>API Connector, Scrollspy, Ticker"]
        CSS["src/public/css/styles.css<br/>(3060 lines, 6 @layers, light-dark)"]
        EXT_FONTS["Google Fonts & Material Symbols CDN"]
    end

    subgraph Gateway["Node.js API Gateway (server.js :3000)"]
        MW_HDR["Security Headers<br/>(Missing CSP, HSTS, X-Powered-By off)"]
        MW_CORS["cors() Wildcard *"]
        MW_BODY["express.json / urlencoded (64kb)"]
        RT_ROOT["GET / -> EJS render"]
        RT_STATIC["GET /static -> dist/index.html"]
        RT_HEALTH["GET /health"]
    end

    subgraph Microservices["Mounted Express Routers (services/)"]
        SVC_COMP["compliance-service/index.js<br/>/api/compliance/{rules,deadlines,radar-summary,calendar}"]
        DATA_STAT["statutory-data.json<br/>(4 rules + 6 markers)"]
        SVC_CONS["consultation-service/index.js<br/>/api/consultations/{practice-areas,book,quick-callback,inquiries}"]
        DATA_MEM["In-Memory Arrays<br/>consultations[], quickCallbacks[]"]
        SVC_OFF["offices-service/index.js<br/>/api/offices/{,:id,:id/status}"]
    end

    subgraph BuildSync["Static Build & Sync (scripts/build.js)"]
        BLD_DIST["dist/ (index.html, css, js, assets)"]
        BLD_ROOT["Root Clones (index.html, css/, js/)"]
    end

    UI_HTML --> CSS
    UI_HTML --> EXT_FONTS
    UI_HTML --> JS_DRAWER & JS_COMP & JS_CONS & JS_APP

    JS_APP -->|GET /api/offices| SVC_OFF
    JS_APP -->|GET /api/compliance/rules| SVC_COMP
    JS_APP -->|POST /api/consultations/book| SVC_CONS
    JS_APP -->|POST /api/consultations/quick-callback| SVC_CONS
    JS_APP -.->|calls window.*| JS_COMP & JS_CONS

    RT_ROOT --> UI_HTML
    Gateway --> MW_HDR --> MW_CORS --> MW_BODY
    Gateway --> SVC_COMP & SVC_CONS & SVC_OFF
    SVC_COMP --> DATA_STAT
    SVC_CONS --> DATA_MEM

    BLD_DIST -.->|copies from src/ & assets/| BuildSync
    BuildSync -->|compiles EJS| UI_HTML
    BuildSync -->|duplicates to root| BLD_ROOT
```

---

## 2. CA Firm Domain & Target Java Knowledge Graph

```mermaid
flowchart LR
    subgraph Actors["CA Firm Stakeholders"]
        CLIENT["Client / MSME / HNI / Contractor"]
        PARTNER["Managing Partner (FCA)"]
        STAFF["Tax & Audit Associate / Article"]
    end

    subgraph CoreDomain["CA Firm Core Entities"]
        ENT_CLIENT["Client Entity<br/>(PAN, GSTIN, TAN, CIN/LLPIN)"]
        ENT_ENG["Engagement / Mandate<br/>(ITR, GST, Sec 44AB Audit, MCA)"]
        ENT_FILING["Statutory Filing & Calendar<br/>(Rule Engine + State Holidays)"]
        ENT_LEAD["Consultation / Callback<br/>(Encrypted PII + Triage Status)"]
        ENT_DOC["Confidential Document Vault<br/>(8-Yr Retention Sec 44AA)"]
        ENT_AUDIT["Immutable Audit & UDIN Log"]
    end

    subgraph ExternalRegs["Regulatory & Comms Systems"]
        ICAI["ICAI Code of Ethics & UDIN Portal"]
        PORTALS["CBDT / GSTN / MCA V3"]
        WA["WhatsApp Business API / Email / SMS"]
    end

    CLIENT -->|Books Consultation / Uploads Docs| ENT_LEAD & ENT_DOC
    PARTNER -->|Reviews & Signs with UDIN| ENT_ENG & ENT_AUDIT
    STAFF -->|Prepares & Tracks Deadlines| ENT_FILING & ENT_ENG
    ENT_ENG --> ENT_CLIENT & ENT_FILING & ENT_DOC
    ENT_ENG --> ICAI & PORTALS
    ENT_LEAD --> WA
```

---

## 3. Node Inventory & Dependency Matrix

| Node ID | Path / Location | Responsibility | Inbound Dependencies | Outbound Dependencies |
| :--- | :--- | :--- | :--- | :--- |
| `srv:gateway` | [server.js](file:///home/meghraj-dhakal/website_redesign/server.js) | HTTP entrypoint, headers, CORS, static mounts, EJS SSR, `/health` | Client browsers, API callers | `compliance-service`, `consultation-service`, `offices-service`, `src/views`, `src/public`, `assets`, `dist` |
| `svc:compliance` | [services/compliance-service/index.js](file:///home/meghraj-dhakal/website_redesign/services/compliance-service/index.js) | Computes `nextDue`, `urgency`, `radar-summary`, `calendar` | `srv:gateway`, `js:app` (`/rules` only) | `statutory-data.json` |
| `svc:consultation` | [services/consultation-service/index.js](file:///home/meghraj-dhakal/website_redesign/services/consultation-service/index.js) | Registers bookings & callbacks, constructs WhatsApp URLs, leaks `/inquiries` | `srv:gateway`, `js:app` | In-memory arrays, `wa.me/918798478199` |
| `svc:offices` | [services/offices-service/index.js](file:///home/meghraj-dhakal/website_redesign/services/offices-service/index.js) | Guwahati & Naharlagun metadata + live IST open/close status | `srv:gateway`, `js:app` | Static `OFFICES` constant, `wa.me` / `maps.google.com` |
| `view:index` + 15 partials | [src/views/index.ejs](file:///home/meghraj-dhakal/website_redesign/src/views/index.ejs) | Complete single-page institutional UI + modals | `srv:gateway` (`GET /`), `scripts/build.js` | `css/styles.css`, `js/*.js`, `assets/*`, Google Fonts CDN |
| `js:drawer` | [src/public/js/drawer.js](file:///home/meghraj-dhakal/website_redesign/src/public/js/drawer.js) | Swipeable `<dialog>` drawer, 3-state theme switcher, legal modal | `scripts.ejs` | `#executiveSlideDrawer`, `#legalNoticeDialog`, `localStorage` |
| `js:compliance` | [src/public/js/compliance.js](file:///home/meghraj-dhakal/website_redesign/src/public/js/compliance.js) | IST live clock, monthly grid, urgency radar, category filter, form pre-fill | `scripts.ejs`, `js:app` (`setComplianceItems`) | Fallback `complianceItems`, `#deadlinesGrid`, `consultation.ejs` radios |
| `js:consultation` | [src/public/js/consultation.js](file:///home/meghraj-dhakal/website_redesign/src/public/js/consultation.js) | `:user-invalid` + WeakMap ARIA validation, WhatsApp URL, confirmation card | `scripts.ejs`, `js:app` (`getConsultationData`, `showConsultationSuccess`) | `#consultationForm`, `#bookingSuccess` |
| `js:app` | [src/public/js/app.js](file:///home/meghraj-dhakal/website_redesign/src/public/js/app.js) | Ticker pause, sticky header fallback, scrollspy, backend API bridge | `scripts.ejs` | `/api/offices`, `/api/compliance/rules`, `/api/consultations/*`, `js:compliance`, `js:consultation` |
| `build:script` | [scripts/build.js](file:///home/meghraj-dhakal/website_redesign/scripts/build.js) | Renders `index.ejs` & duplicates files to `dist/` and root (`./`) | `npm run build` | `src/views`, `src/public`, `assets`, `dist/`, `./index.html`, `./css`, `./js` |

---

## 4. Detected Cross-Node Divergences & Architectural Risks

These exact edges represent bugs, split-brain logic, or security defects discovered directly from the Knowledge Graph:

1. **Split-Brain Compliance Logic (`js:compliance` vs `svc:compliance`)**:
   - `js:app` fetches ONLY `/api/compliance/rules`, never `/deadlines`, `/radar-summary`, or `/calendar`. All urgency and calendar computations run redundantly in both `compliance.js` and `compliance-service/index.js`.
   - `compliance-service` hardcodes `FY 2026-27` (`index.js#L165`), while `compliance.js` dynamically computes `getFiscalYearLabel()`.
   - `statutory-data.json` uses `"displayDate": "15th March / Dec / Sep / Jun"` & `"MCA V3 Portal"`, while `compliance.js` uses `'15th Mar / Jun / Sep / Dec'` & `'31st October'`.
   - `/api/compliance/calendar` marks `MCA` on days `30` and `31` of **every** month instead of October only.
2. **Inconsistent Firm Contact & Practice Area Contracts**:
   - Guwahati email is `info@dbhattarai.co.in` in `offices-service/index.js#L12`, but `d.bhattarai@mail.ca.in` in `head.ejs#L28`, `offices.ejs#L46`, `footer.ejs#L38`, and `drawer.ejs#L118`.
   - `consultation-service/index.js` defines `PRACTICE_AREAS` (`GST & Indirect Tax`, `Accounting & Payroll`, etc.), while `consultation.ejs` renders different labels (`GST Filing & Audit`, `Accounting & MIS`) and `consultation.js` submits display text instead of canonical IDs.
3. **Unauthenticated PII Leak (`api:cons_inquiries`)**:
   - `GET /api/consultations/inquiries` publicly dumps client names, phone numbers, consultation notes, and WhatsApp links with `Access-Control-Allow-Origin: *`.
4. **Silent Backend Error Swallowing (`js:app` -> `api:cons_book` / `api:cons_callback`)**:
   - If the server returns HTTP `400`, `413`, `429`, or `500`, `app.js` ignores non-OK status codes and shows a fake client-generated success card / `"Callback Queued ✓"` message.
5. **Triple Static Duplication (`src/public/`, `./`, `dist/`)**:
   - `scripts/build.js` duplicates compiled HTML/CSS/JS into both `dist/` and project root (`./index.html`, `./css/`, `./js/`), creating stale-file hazards.
6. **External Render/Icon Dependency (`ext:google_fonts`)**:
   - Material Symbols rely on Google Fonts CDN; offline/blocked clients render raw ligature strings (`verified_user`, `arrow_forward`, `priority_high`) inline beside text.

---

## 5. Why This Graph Dictates the Java Migration

Moving from the current Node.js prototype to a **Java** backend + hardened frontend directly resolves:
- **Cold-start & Latency**: GraalVM Native Image or Java 21/25 Virtual Threads + JTE/Thymeleaf SSR + Caffeine in-memory cache eliminates Node JSON re-parsing and reduces TTFB, while self-hosting fonts/assets removes third-party CDN latency.
- **Security & Confidentiality (Mandatory for CA Firms)**: Spring Security (JWT/OAuth2 + MFA), Jakarta Bean Validation, CSRF, strict CORS, Bucket4j rate limiting, CSP/HSTS headers, and encrypted PostgreSQL persistence protect sensitive client financial/tax inquiries under ICAI confidentiality obligations.
- **Single Source of Truth**: Strongly typed Java `record` DTOs, `java.time.ZoneId.of("Asia/Kolkata")` (`LocalDate`/`ZonedDateTime`), and a single SQL-backed statutory rule engine eliminate all timezone, calendar, and contract divergences.
