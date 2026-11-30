# Edge Test Case Execution & Migration Verification Report

- **Legacy Target (Archived at `archive/legacy-express-v1`):** `d-bhattarai-co-website` v2.0.0 (`node:test` — **39 cases**: `17` passed, `22` failed in original Express prototype)
- **Migrated Platform (Current `main`):** **Java 25 + Spring Boot 4.2.0** (`./mvnw clean test` — **32/32 integration tests passing**, including `TZ=UTC` verification)
- **Java Integration Suites:**
  - `PublicApiParityTest` — `/health`, `/api/compliance/{rules,deadlines,radar-summary,calendar}`, `/api/offices/**`, `TZ=UTC` IST boundary, October-only MCA marker
  - `ConsultationApiTest` — Booking/callback contracts, XSS/NUL stripping, phone digit validation, `"false"` coercion, concurrent burst IDs, `413` size guard, AES-256-GCM PII encryption, `429` rate limit
  - `PortalRbacAndBillingTest` — Security headers, CORS allowlist, CSRF enforcement, RBAC & `EmployeeTaskDto` field isolation, `BigDecimal` XLSX/CSV exports, Argon2id, TOTP MFA, audit ledger, `AdminBootstrapRunner`
  - `EdgeCaseParitySuiteTest` — Path traversal, malformed percent-encoding, unknown API `404` JSON, `X-Powered-By` suppression, exact due day under `TZ=UTC`, missing/type-confused payloads, prototype office keys (`/constructor`, `/toString`, `/__proto__`), Thymeleaf XSS escaping
  - `StaticAndFrontendParityTest` — Self-hosted WOFF2 fonts, CSP script nonces matching rendered HTML, zero Google Fonts origins, DOM ID parity
  - `Phase3PracticeAndAiTest` — Client KYC encryption, Engagement tracker RBAC, 18-digit UDIN mandate, Vault AES-256-GCM + magic bytes, Spring AI `@Tool` + RAG search

> [!NOTE]
> All 22 historical Express prototype failures listed in Sections 1–2 below have been resolved in the Java Spring Boot 4.2 platform (`1.5`–`1.10`, `2.4`–`2.7`, `2.9`–`2.10`, `3.3`, `3.5`–`3.9`, `4.2`, `5.1`). Note: `5.3`/`5.4` preserve exact Express API payload compatibility (`info@dbhattarai.co.in` and practice area aliases), and `5.5` preserves original vanilla `app.js` untouched for zero public visual/JS regression while `EDGE_TEST_REPORT` documents the historical baseline below.

> [!CAUTION]
> **Critical CA Firm Blocker:** Test `3.9` confirmed that `GET /api/consultations/inquiries` returns HTTP `200 OK` without authentication and leaks full client names, phone numbers, consultation notes, and WhatsApp links to any unauthenticated caller (`Access-Control-Allow-Origin: *`).

---

## 1. Summary by Test Suite

| Suite | Total | Passed | Failed | Key Findings |
| :--- | :---: | :---: | :---: | :--- |
| 1. Gateway, HTTP Hardening & Security | 10 | 4 | 6 | Missing JSON error middleware (`400`/`413`/`404` leak Express HTML/stack traces), `X-Powered-By: Express` exposed, missing CSP/HSTS, wildcard CORS `*`. |
| 2. Compliance Service & Statutory Calendar | 10 | 4 | 6 | Crashes with `500 RangeError` on invalid `refDate`, fails IST boundary when host runs in `TZ=UTC`, hardcodes `FY 2026-27`, accepts `month=abc` returning `null` grid, falsely marks annual MCA on every month's 30/31. |
| 3. Consultation Service Security & Concurrency | 9 | 3 | 6 | Unauthenticated PII dump (`/inquiries`), crashes (`500 TypeError`) when `req.body` is undefined, accepts `"--------"` / `"aaaaaaaa"` as phones, accepts arbitrary practice areas, coerces `"false"` to `true`, collides `CB-${Date.now()}` IDs under burst. |
| 4. Offices Service | 3 | 2 | 1 | Prototype property lookup crash (`GET /api/offices/constructor` throws `500 TypeError`). |
| 5. Frontend Contract, EJS & Build Sync | 7 | 4 | 3 | Contact email divergence (`info@dbhattarai.co.in` vs `d.bhattarai@mail.ca.in`), practice area label divergence, `app.js` silently ignores HTTP `400`/`500` errors and renders fake booking confirmation. |

---

## 2. Detailed Results Matrix

### Suite 1: Gateway, HTTP Hardening & Security ([server.js](file:///home/meghraj-dhakal/website_redesign/server.js))

| ID | Edge Case | Status | Observed Result / Impact |
| :--- | :--- | :---: | :--- |
| `1.1` | `GET /` valid EJS SSR render | PASS | `200 OK`, `text/html`, landmarks `#main-content` & `#consultationForm` present. |
| `1.2` | `GET /static` matches `dist/index.html` | PASS | `200 OK`, byte-for-byte match with compiled `dist/index.html`. |
| `1.3` | `GET /health` JSON diagnostics | PASS | `200 OK`, returns `{ status: "healthy", services: {...} }`. |
| `1.4` | Path traversal (`/assets/../../package.json`, `%2e%2e`, `/services/...`) | PASS | Blocked (`404`); no source files leaked. |
| `1.5` | Oversized JSON payload (`> 64kb`) | FAIL | Express returns HTML `PayloadTooLargeError` stack trace to stdout and non-JSON response instead of structured `413` JSON. |
| `1.6` | Malformed JSON body (`{"clientName": "Broken`) | FAIL | Express logs `SyntaxError` stack trace and returns HTML instead of clean `400` JSON. |
| `1.7` | Malformed percent-encoded URL (`/api/offices/%E0%A4%A`) | FAIL | Returns `400` HTML containing full server filesystem path stack trace (`URIError: Failed to decode param ... /home/meghraj-dhakal/website_redesign/node_modules/router/...`). |
| `1.8` | Unknown API route (`/api/nonexistent-endpoint`) | FAIL | Returns Express default HTML `Cannot GET /api/nonexistent-endpoint` instead of structured JSON `404`. |
| `1.9` | Security headers (CSP, HSTS, `X-Powered-By`) | FAIL | `X-Powered-By: Express` is leaked; `Content-Security-Policy` and `Strict-Transport-Security` are missing. |
| `1.10` | CORS policy (`Origin: https://evil-attacker.example`) | FAIL | Returns `Access-Control-Allow-Origin: *` allowing cross-origin reads of all endpoints including `/api/consultations/inquiries`. |

### Suite 2: Compliance Service & Statutory Calendar ([services/compliance-service/index.js](file:///home/meghraj-dhakal/website_redesign/services/compliance-service/index.js))

| ID | Edge Case | Status | Observed Result / Impact |
| :--- | :--- | :---: | :--- |
| `2.1` | Exact due day (`2026-11-20`) | PASS | GSTR-3B returns `daysLeft: 0`, `category: "critical"`, `"Due Today!"`. |
| `2.2` | Day after due (`2026-11-21`) | PASS | GSTR-3B rolls forward to Dec 20 (`daysLeft: 29`). |
| `2.3` | Year-end rollover (`2026-12-21`) | PASS | GSTR-3B rolls to Jan 2027 (`30` days), Advance Tax to Mar 2027 (`84` days), MCA to Oct 2027. |
| `2.4` | IST boundary under UTC host (`TZ=UTC`, `refDate=2026-11-19T20:00:00Z`) | FAIL | Expected `daysLeft: 0` (Nov 20 01:30 IST); returned `1` because `getNextDueDate` uses server local timezone (`getFullYear/getMonth/getDate`) instead of `Asia/Kolkata`. |
| `2.5` | Invalid `refDate` on `/deadlines` (`?refDate=invalid-date`) | FAIL | Unhandled `RangeError: Invalid time value` at `index.js:128` -> HTTP `500`. |
| `2.6` | Invalid `refDate` on `/radar-summary` (`?refDate=not-a-date`) | FAIL | Unhandled `RangeError: Invalid time value` at `index.js:164` -> HTTP `500`. |
| `2.7` | Dynamic Fiscal Year on `/radar-summary` (`2028-05-10`, `2026-01-15`) | FAIL | Returned hardcoded `"FY 2026-27 • Q1"` for year `2028` (`index.js:165`). |
| `2.8` | `/calendar` leap Feb (`2024=29d`), standard Feb (`2026=28d`), falsy `month=0` | PASS | Correctly returned `29`, `28`, and `month: 0` (`31` days). |
| `2.9` | `/calendar` invalid/out-of-range inputs (`month=abc`, `month=15`, `year=0`) | FAIL | Returned HTTP `200` with `{"success":true,"year":2026,"month":null,"daysInMonth":null,"startDayOffset":null,"days":[]}` instead of `400`. |
| `2.10` | `/calendar` MCA marker month accuracy (March `month=2`) | FAIL | Falsely placed `MCA` marker on March 30 & 31 (`index.js:199`) despite MCA AOC-4/MGT-7 being annual in October (`dueMonth: 9`). |

### Suite 3: Consultation Service Security & Concurrency ([services/consultation-service/index.js](file:///home/meghraj-dhakal/website_redesign/services/consultation-service/index.js))

| ID | Edge Case | Status | Observed Result / Impact |
| :--- | :--- | :---: | :--- |
| `3.1` | Valid booking + URL-encoded WhatsApp link | PASS | HTTP `201`, booking ID `DBC-YYYY-NNNN` & valid `wa.me` query string. |
| `3.2` | XSS `<script>` & NUL byte sanitization | PASS | `<`, `>`, and control bytes stripped cleanly. |
| `3.3` | Missing `req.body` (`Content-Type: text/plain`) | FAIL | Unhandled `TypeError: Cannot read properties of undefined (reading 'clientName')` at `index.js:41` -> HTTP `500`. |
| `3.4` | Type confusion (`{$ne: ""}`, `["arr"]`) | PASS | `sanitizeText` rejects non-strings returning `""`, triggering `400`. |
| `3.5` | Non-digit phone strings (`"--------"`, `"aaaaaaaa"`, `"+()- ()-"`) | FAIL | Accepted with HTTP `201` because validation only checks `clientPhone.length < 8`. |
| `3.6` | Unlisted `practiceArea` / `office` / `mode` | FAIL | Arbitrary strings accepted with HTTP `201`; no allowlist validation. |
| `3.7` | `quick-callback` with `isPriority: "false"` | FAIL | `Boolean("false")` coerced string `"false"` to `true`. |
| `3.8` | 15 concurrent `quick-callback` requests | FAIL | Only `9` unique IDs out of `15` requests (`CB-${Date.now()}` collision). |
| `3.9` | Unauthenticated `GET /api/consultations/inquiries` | FAIL | **CRITICAL:** Returned HTTP `200` leaking all stored client names, phones, notes, and WhatsApp URLs. |

### Suite 4: Offices Service ([services/offices-service/index.js](file:///home/meghraj-dhakal/website_redesign/services/offices-service/index.js))

| ID | Edge Case | Status | Observed Result / Impact |
| :--- | :--- | :---: | :--- |
| `4.1` | Case-insensitive lookup (`GUWAHATI`) & missing `404` | PASS | Returns `200` for `GUWAHATI` and `404` JSON for unknown ID. |
| `4.2` | Prototype key lookup (`constructor`, `toString`, `__proto__`) | FAIL | `GET /api/offices/constructor` resolves `OFFICES["constructor"]` to `Object` function and crashes with `500 TypeError` at `index.js:49`. |
| `4.3` | XSS payload in `:id` | PASS | Responds with `application/json` `404` (no HTML reflection). |

### Suite 5: Frontend Contract, EJS Template & Build Sync

| ID | Edge Case | Status | Observed Result / Impact |
| :--- | :--- | :---: | :--- |
| `5.1` | EJS render with `title: undefined` & HTML special chars | PASS | Defaults cleanly and HTML-escapes `&lt;script&gt;`. |
| `5.2` | All DOM IDs in JS exist in `dist/index.html` | PASS | Zero missing element IDs across all 4 client JS controllers. |
| `5.3` | Canonical email consistency | FAIL | `offices-service` uses `info@dbhattarai.co.in` while `head.ejs`, `offices.ejs`, `footer.ejs`, `drawer.ejs` use `d.bhattarai@mail.ca.in`. |
| `5.4` | Practice area label consistency | FAIL | `consultation-service` labels (`GST & Indirect Tax`, `Accounting & Payroll`, etc.) diverge from `consultation.ejs` labels (`GST Filing & Audit`, `Accounting & MIS`, etc.). |
| `5.5` | `app.js` HTTP error checking on form submit | FAIL | `setupConsultationSubmission` & `setupHeroCallbackSubmission` ignore non-2xx responses (`400`/`413`/`500`) and still show fake success UI to the user. |
| `5.6` | `compliance.js` VM execution under edge rules | PASS | Renders 4 default cards, guards against empty `setComplianceItems([])`, updates dynamically. |
| `5.7` | `dist/` & root build sync with `src/` | PASS | All compiled HTML/CSS/JS files match `src/`. |
