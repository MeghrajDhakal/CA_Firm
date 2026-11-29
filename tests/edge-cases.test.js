const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { execFileSync } = require('node:child_process');
const ejs = require('ejs');

const app = require('../server');

let server;
let baseUrl;

function request(urlPath, options = {}) {
  return new Promise((resolve, reject) => {
    const url = new URL(urlPath, baseUrl);
    const req = http.request(
      url,
      {
        method: options.method || 'GET',
        headers: options.headers || {}
      },
      (res) => {
        const chunks = [];
        res.on('data', (c) => chunks.push(c));
        res.on('end', () => {
          const body = Buffer.concat(chunks).toString('utf8');
          let json = null;
          try {
            json = JSON.parse(body);
          } catch {
            // non-JSON response
          }
          resolve({
            status: res.statusCode,
            headers: res.headers,
            body,
            json
          });
        });
      }
    );
    req.on('error', reject);
    if (options.body !== undefined) {
      req.write(options.body);
    }
    req.end();
  });
}

test.before(async () => {
  await new Promise((resolve) => {
    server = app.listen(0, '127.0.0.1', () => {
      const addr = server.address();
      baseUrl = `http://127.0.0.1:${addr.port}`;
      resolve();
    });
  });
});

test.after(async () => {
  if (server) {
    await new Promise((resolve) => server.close(resolve));
  }
});

/* ==========================================================================
   1. GATEWAY, ROUTING, PATH TRAVERSAL & SECURITY HEADERS
   ========================================================================== */
test.describe('1. Gateway, HTTP Hardening & Security Edge Cases', () => {
  test('1.1 GET / renders valid HTML with expected title and landmarks', async () => {
    const res = await request('/');
    assert.equal(res.status, 200);
    assert.match(res.headers['content-type'], /text\/html/);
    assert.match(res.body, /D Bhattarai &amp; Co|D Bhattarai & Co/);
    assert.match(res.body, /id="main-content"/);
    assert.match(res.body, /id="consultationForm"/);
  });

  test('1.2 GET /static matches compiled dist/index.html', async () => {
    const res = await request('/static');
    assert.equal(res.status, 200);
    const distHtml = fs.readFileSync(path.join(__dirname, '..', 'dist', 'index.html'), 'utf8');
    assert.equal(res.body, distHtml);
  });

  test('1.3 GET /health returns healthy JSON structure', async () => {
    const res = await request('/health');
    assert.equal(res.status, 200);
    assert.equal(res.json?.status, 'healthy');
    assert.equal(res.json?.services?.gateway, 'online');
    assert.equal(res.json?.services?.complianceService, 'online');
    assert.equal(res.json?.services?.consultationService, 'online');
    assert.equal(res.json?.services?.officesService, 'online');
  });

  test('1.4 Path traversal attempts cannot leak server.js or package.json', async () => {
    const payloads = [
      '/assets/../../package.json',
      '/assets/%2e%2e/%2e%2e/package.json',
      '/js/../../server.js',
      '/css/../../../etc/passwd',
      '/services/consultation-service/index.js'
    ];
    for (const p of payloads) {
      const res = await request(p);
      assert.notEqual(res.status, 200, `Path traversal succeeded on ${p}`);
      assert.doesNotMatch(res.body, /"dependencies"|express\.Router/);
    }
  });

  test('1.5 Oversized JSON payload (>64kb) is rejected cleanly with 413 JSON', async () => {
    const hugeNotes = 'A'.repeat(80 * 1024);
    const res = await request('/api/consultations/book', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ clientName: 'Test Client', clientPhone: '9876543210', notes: hugeNotes })
    });
    assert.equal(res.status, 413);
    assert.ok(res.json, 'Expected structured JSON 413 error instead of Express HTML error page');
  });

  test('1.6 Malformed JSON body returns clean 400 JSON without stack/HTML leak', async () => {
    const res = await request('/api/consultations/book', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: '{"clientName": "Broken'
    });
    assert.equal(res.status, 400);
    assert.ok(res.json && res.json.success === false, 'Expected JSON error response for malformed JSON');
    assert.doesNotMatch(res.body, /SyntaxError|node_modules|<pre>/i);
  });

  test('1.7 Malformed percent-encoded URL returns 400 without Express URIError stack leak', async () => {
    const res = await request('/api/offices/%E0%A4%A');
    assert.equal(res.status, 400);
    assert.doesNotMatch(res.body, /URIError|node_modules|<pre>/i);
  });

  test('1.8 Unknown API route returns structured JSON 404 (not Express HTML "Cannot GET")', async () => {
    const res = await request('/api/nonexistent-endpoint');
    assert.equal(res.status, 404);
    assert.ok(res.json && res.json.success === false, 'Expected structured JSON 404 on unknown /api route');
  });

  test('1.9 Security headers include baseline protections AND production CA hardening (CSP, HSTS, no X-Powered-By)', async () => {
    const res = await request('/health');
    assert.equal(res.headers['x-content-type-options'], 'nosniff');
    assert.equal(res.headers['x-frame-options'], 'SAMEORIGIN');
    assert.equal(res.headers['referrer-policy'], 'strict-origin-when-cross-origin');
    assert.equal(res.headers['cross-origin-opener-policy'], 'same-origin-allow-popups');
    assert.equal(res.headers['permissions-policy'], 'camera=(), microphone=(), geolocation=()');

    // Production CA hardening assertions
    assert.equal(res.headers['x-powered-by'], undefined, 'X-Powered-By header leaks Express framework');
    assert.ok(res.headers['content-security-policy'], 'Missing Content-Security-Policy header');
    assert.ok(res.headers['strict-transport-security'], 'Missing Strict-Transport-Security (HSTS) header');
  });

  test('1.10 CORS policy must NOT allow wildcard (*) origin on API endpoints', async () => {
    const res = await request('/api/consultations/inquiries', {
      headers: { Origin: 'https://evil-attacker.example' }
    });
    assert.notEqual(
      res.headers['access-control-allow-origin'],
      '*',
      'Wildcard CORS (*) exposes API responses to arbitrary origins'
    );
  });
});

/* ==========================================================================
   2. COMPLIANCE SERVICE EDGE CASES
   ========================================================================== */
test.describe('2. Compliance Service & Statutory Calendar Edge Cases', () => {
  test('2.1 Exact due day (2026-11-20) marks GSTR-3B as Due Today! (daysLeft=0)', async () => {
    const res = await request('/api/compliance/deadlines?refDate=2026-11-20T06:00:00Z');
    assert.equal(res.status, 200);
    const gstr3b = res.json.deadlines.find((d) => d.id === 'gstr-3b');
    assert.ok(gstr3b);
    assert.equal(gstr3b.urgency.daysLeft, 0);
    assert.equal(gstr3b.urgency.category, 'critical');
    assert.equal(gstr3b.urgency.daysLeftText, 'Due Today!');
  });

  test('2.2 Day after due (2026-11-21) rolls GSTR-3B to next month (Dec 20)', async () => {
    const res = await request('/api/compliance/deadlines?refDate=2026-11-21T06:00:00Z');
    assert.equal(res.status, 200);
    const gstr3b = res.json.deadlines.find((d) => d.id === 'gstr-3b');
    assert.equal(gstr3b.urgency.daysLeft, 29);
    assert.equal(gstr3b.urgency.category, 'open');
  });

  test('2.3 Year-end rollover (2026-12-21) rolls GSTR-3B to Jan 2027 & Advance Tax to Mar 2027', async () => {
    const res = await request('/api/compliance/deadlines?refDate=2026-12-21T06:00:00Z');
    assert.equal(res.status, 200);
    const gstr3b = res.json.deadlines.find((d) => d.id === 'gstr-3b');
    const advTax = res.json.deadlines.find((d) => d.id === 'advance-tax');
    const mca = res.json.deadlines.find((d) => d.id === 'mca-filing');

    assert.equal(gstr3b.urgency.daysLeft, 30); // Dec 21 -> Jan 20
    assert.equal(advTax.urgency.daysLeft, 84); // Dec 21 -> Mar 15, 2027
    assert.match(mca.dueFormatted, /2027/);
  });

  test('2.4 IST timezone boundary: 2026-11-19T20:00:00Z is Nov 20 01:30 IST even when server runs in UTC', () => {
    const out = execFileSync(
      process.execPath,
      [
        '-e',
        `const http=require('http');const app=require('./server');const s=app.listen(0,'127.0.0.1',()=>{http.get('http://127.0.0.1:'+s.address().port+'/api/compliance/deadlines?refDate=2026-11-19T20:00:00Z',r=>{let b='';r.on('data',c=>b+=c);r.on('end',()=>{console.log(b);s.close();});});});`
      ],
      {
        cwd: path.join(__dirname, '..'),
        env: { ...process.env, TZ: 'UTC' },
        encoding: 'utf8'
      }
    );
    const data = JSON.parse(out);
    const gstr3b = data.deadlines.find((d) => d.id === 'gstr-3b');
    // Under UTC host TZ (cloud Docker/VM default), 2026-11-19T20:00Z must still resolve to Nov 20 IST (daysLeft=0)
    assert.equal(gstr3b.urgency.daysLeft, 0, `Under TZ=UTC, expected IST Nov 20 (daysLeft=0), got ${gstr3b.urgency.daysLeft}`);
  });

  test('2.5 Invalid refDate parameter returns HTTP 400 instead of 500 RangeError crash', async () => {
    const res = await request('/api/compliance/deadlines?refDate=invalid-date');
    assert.equal(res.status, 400, `Expected 400 for invalid refDate, got ${res.status}`);
    assert.equal(res.json?.success, false);
  });

  test('2.6 Invalid refDate on /radar-summary returns HTTP 400 instead of 500 RangeError crash', async () => {
    const res = await request('/api/compliance/radar-summary?refDate=not-a-date');
    assert.equal(res.status, 400, `Expected 400 for invalid refDate, got ${res.status}`);
    assert.equal(res.json?.success, false);
  });

  test('2.7 /radar-summary fiscalQuarter dynamically reflects refDate year (not hardcoded FY 2026-27)', async () => {
    const res2028 = await request('/api/compliance/radar-summary?refDate=2028-05-10T06:00:00Z');
    assert.equal(res2028.status, 200);
    assert.match(
      res2028.json.fiscalQuarter,
      /FY 2028-29.*Q1/,
      `Expected FY 2028-29 Q1, got "${res2028.json.fiscalQuarter}"`
    );

    const resJan2026 = await request('/api/compliance/radar-summary?refDate=2026-01-15T06:00:00Z');
    assert.equal(resJan2026.status, 200);
    assert.match(
      resJan2026.json.fiscalQuarter,
      /FY 2025-26.*Q4/,
      `Expected FY 2025-26 Q4, got "${resJan2026.json.fiscalQuarter}"`
    );
  });

  test('2.8 /calendar handles leap Feb (2024=29d), non-leap Feb (2026=28d), and falsy month=0 (Jan)', async () => {
    const leapFeb = await request('/api/compliance/calendar?year=2024&month=1');
    assert.equal(leapFeb.status, 200);
    assert.equal(leapFeb.json.daysInMonth, 29);

    const stdFeb = await request('/api/compliance/calendar?year=2026&month=1');
    assert.equal(stdFeb.status, 200);
    assert.equal(stdFeb.json.daysInMonth, 28);

    const jan = await request('/api/compliance/calendar?year=2026&month=0');
    assert.equal(jan.status, 200);
    assert.equal(jan.json.month, 0);
    assert.equal(jan.json.daysInMonth, 31);
  });

  test('2.9 /calendar rejects non-numeric/out-of-range year & month with HTTP 400', async () => {
    const badMonth = await request('/api/compliance/calendar?year=2026&month=abc');
    assert.equal(badMonth.status, 400, `Expected 400 for month=abc, got ${badMonth.status} (${JSON.stringify(badMonth.json)})`);

    const overflowMonth = await request('/api/compliance/calendar?year=2026&month=15');
    assert.equal(overflowMonth.status, 400, `Expected 400 for month=15, got ${overflowMonth.status}`);

    const zeroYear = await request('/api/compliance/calendar?year=0&month=5');
    assert.equal(zeroYear.status, 400, `Expected 400 for year=0, got ${zeroYear.status}`);
  });

  test('2.10 /calendar does NOT mark annual Oct MCA deadline on March 30/31', async () => {
    const mar = await request('/api/compliance/calendar?year=2026&month=2');
    assert.equal(mar.status, 200);
    const day30 = mar.json.days.find((d) => d.day === 30);
    const day31 = mar.json.days.find((d) => d.day === 31);
    assert.ok(!day30.markers.includes('MCA'), 'Annual October MCA deadline falsely marked in March');
    assert.ok(!day31.markers.includes('MCA'), 'Annual October MCA deadline falsely marked in March');
  });
});

/* ==========================================================================
   3. CONSULTATION SERVICE EDGE CASES & SECURITY
   ========================================================================== */
test.describe('3. Consultation Service Security, Validation & Concurrency Edge Cases', () => {
  test('3.1 Valid booking creates record and encodes safe WhatsApp URL', async () => {
    const res = await request('/api/consultations/book', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        clientName: 'Assam Infra Pvt Ltd',
        clientPhone: '+91 98765 43210',
        practiceArea: 'gst',
        office: 'guwahati',
        mode: 'in_person',
        notes: 'Sec 73 GST notice for FY 2022-23 & ITC mismatch'
      })
    });
    assert.equal(res.status, 201);
    assert.equal(res.json.success, true);
    assert.match(res.json.booking.bookingId, /^DBC-\d{4}-\d{4}$/);
    assert.match(res.json.booking.whatsappUrl, /^https:\/\/wa\.me\/918798478199\?text=/);
  });

  test('3.2 XSS & control characters stripped cleanly from consultation fields', async () => {
    const res = await request('/api/consultations/book', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        clientName: '<script>alert(1)</script>Rohan\u0000',
        clientPhone: '+91 9876543210',
        notes: '<img src=x onerror=alert(1)>Need ITR help'
      })
    });
    assert.equal(res.status, 201);
    assert.ok(!res.json.booking.clientName.includes('<'));
    assert.ok(!res.json.booking.clientName.includes('>'));
    assert.ok(!res.json.booking.notes.includes('<'));
  });

  test('3.3 Missing req.body (text/plain or empty body) returns 400 JSON instead of 500 TypeError crash', async () => {
    const res = await request('/api/consultations/book', {
      method: 'POST',
      headers: { 'Content-Type': 'text/plain' },
      body: 'plain text payload'
    });
    assert.equal(res.status, 400, `Expected 400 when body is not parsed, got ${res.status}`);
    assert.equal(res.json?.success, false);
  });

  test('3.4 Type confusion (object/array fields like NoSQL operator {$ne:""}) safely rejected with 400', async () => {
    const res = await request('/api/consultations/book', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        clientName: { $ne: '' },
        clientPhone: ['9876543210']
      })
    });
    assert.equal(res.status, 400);
    assert.equal(res.json?.success, false);
  });

  test('3.5 Non-digit fake phone numbers ("--------", "aaaaaaaa", "+()- ()-") rejected with 400', async () => {
    const badPhones = ['--------', 'aaaaaaaa', '+()- ()-', '        '];
    for (const phone of badPhones) {
      const res = await request('/api/consultations/book', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          clientName: 'Valid Client',
          clientPhone: phone
        })
      });
      assert.equal(res.status, 400, `Invalid phone "${phone}" was accepted with HTTP ${res.status}`);
    }
  });

  test('3.6 Unlisted practiceArea / office / mode values rejected with 400', async () => {
    const res = await request('/api/consultations/book', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        clientName: 'Test Entity',
        clientPhone: '9876543210',
        practiceArea: 'INJECTED_ARBITRARY_AREA',
        office: 'FAKE_OFFICE',
        mode: 'TELEPATHY'
      })
    });
    assert.equal(res.status, 400, `Unlisted practiceArea/office/mode accepted with HTTP ${res.status}`);
  });

  test('3.7 Quick-callback string "false" for isPriority must NOT evaluate to boolean true', async () => {
    const res = await request('/api/consultations/quick-callback', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        name: 'Priority Bug Check',
        phone: '9876543210',
        topic: 'Income Tax',
        isPriority: 'false'
      })
    });
    assert.equal(res.status, 201);
    assert.equal(res.json.callback.isPriority, false, 'String "false" was coerced to Boolean true');
  });

  test('3.8 Concurrent burst of quick-callbacks generates unique IDs without Date.now() collision', async () => {
    const responses = await Promise.all(
      Array.from({ length: 15 }, (_, i) =>
        request('/api/consultations/quick-callback', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            name: `Burst Client ${i}`,
            phone: '9876543210',
            topic: 'GST'
          })
        })
      )
    );
    const ids = responses.map((r) => r.json?.callback?.id);
    const uniqueIds = new Set(ids);
    assert.equal(uniqueIds.size, ids.length, `Detected duplicate callback IDs in burst: ${ids.join(', ')}`);
  });

  test('3.9 CONFIDENTIALITY CRITICAL: GET /api/consultations/inquiries must require authentication (401/403)', async () => {
    // First register a sensitive inquiry
    await request('/api/consultations/book', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        clientName: 'Confidential PAN ABCDE1234F Corp',
        clientPhone: '+91 99999 88888',
        notes: 'Undisclosed scrutiny notice u/s 148'
      })
    });

    const unauthRes = await request('/api/consultations/inquiries');
    assert.ok(
      unauthRes.status === 401 || unauthRes.status === 403,
      `SECURITY BREACH: Unauthenticated GET /api/consultations/inquiries returned ${unauthRes.status} exposing ${unauthRes.json?.consultationsCount} client records!`
    );
  });
});

/* ==========================================================================
   4. OFFICES SERVICE EDGE CASES
   ========================================================================== */
test.describe('4. Offices Service Edge Cases', () => {
  test('4.1 Case-insensitive lookup works and unknown ID returns 404 JSON', async () => {
    const g = await request('/api/offices/GUWAHATI');
    assert.equal(g.status, 200);
    assert.equal(g.json.office.id, 'guwahati');

    const missing = await request('/api/offices/itangar');
    assert.equal(missing.status, 404);
    assert.equal(missing.json.success, false);
  });

  test('4.2 Prototype property keys (constructor, toString, __proto__) return 404, NOT 500 crash', async () => {
    for (const protoKey of ['constructor', 'toString', 'valueOf', '__proto__']) {
      const res = await request(`/api/offices/${protoKey}`);
      assert.equal(res.status, 404, `Prototype key "${protoKey}" returned HTTP ${res.status} instead of 404!`);
      assert.equal(res.json?.success, false);
    }
  });

  test('4.3 XSS payload in office ID returns JSON content-type, never text/html', async () => {
    const res = await request('/api/offices/%3Cscript%3Ealert(1)%3C%2Fscript%3E');
    assert.equal(res.status, 404);
    assert.match(res.headers['content-type'], /application\/json/);
  });
});

/* ==========================================================================
   5. FRONTEND ENGINE, TEMPLATE, CONTRACT & BUILD SYNCHRONIZATION
   ========================================================================== */
test.describe('5. Frontend Contract, EJS Template & Client Engine Edge Cases', () => {
  test('5.1 EJS template renders safely when title is omitted or contains HTML special chars', () => {
    const indexPath = path.join(__dirname, '..', 'src', 'views', 'index.ejs');
    const tpl = fs.readFileSync(indexPath, 'utf8');

    const renderedDefault = ejs.render(tpl, { title: undefined }, { filename: indexPath });
    assert.match(renderedDefault, /<title>D Bhattarai &amp; Co \| Chartered Accountants/);

    const renderedXss = ejs.render(tpl, { title: '<script>alert(1)</script>' }, { filename: indexPath });
    assert.match(renderedXss, /&lt;script&gt;alert\(1\)&lt;\/script&gt;/);
  });

  test('5.2 All DOM IDs queried by client JS exist in compiled dist/index.html', () => {
    const html = fs.readFileSync(path.join(__dirname, '..', 'dist', 'index.html'), 'utf8');
    const jsFiles = ['drawer.js', 'compliance.js', 'consultation.js', 'app.js'];
    const missingIds = [];

    for (const file of jsFiles) {
      const src = fs.readFileSync(path.join(__dirname, '..', 'src', 'public', 'js', file), 'utf8');
      const regex = /getElementById\(['"]([A-Za-z0-9_-]+)['"]\)/g;
      let m;
      while ((m = regex.exec(src)) !== null) {
        const id = m[1];
        if (!html.includes(`id="${id}"`) && !html.includes(`id='${id}'`)) {
          missingIds.push(`${file}: #${id}`);
        }
      }
    }
    assert.deepEqual(missingIds, [], `Missing DOM IDs referenced by JS: ${missingIds.join(', ')}`);
  });

  test('5.3 Canonical contact email consistency across offices-service and views', () => {
    const officesServiceSrc = fs.readFileSync(
      path.join(__dirname, '..', 'services', 'offices-service', 'index.js'),
      'utf8'
    );
    const officesPartial = fs.readFileSync(
      path.join(__dirname, '..', 'src', 'views', 'partials', 'offices.ejs'),
      'utf8'
    );
    const headPartial = fs.readFileSync(
      path.join(__dirname, '..', 'src', 'views', 'partials', 'head.ejs'),
      'utf8'
    );

    const svcEmail = officesServiceSrc.match(/email:\s*'([^']+)'/)?.[1];
    const viewEmail = officesPartial.match(/mailto:([^"]+)/)?.[1];
    const ldEmail = headPartial.match(/"email":\s*"([^"]+)"/)?.[1];

    assert.equal(svcEmail, viewEmail, `Email mismatch: offices-service has "${svcEmail}" vs offices.ejs "${viewEmail}"`);
    assert.equal(svcEmail, ldEmail, `Email mismatch: offices-service has "${svcEmail}" vs JSON-LD "${ldEmail}"`);
  });

  test('5.4 Practice Area labels & IDs stay consistent between consultation-service and consultation.ejs', () => {
    const svcSrc = fs.readFileSync(
      path.join(__dirname, '..', 'services', 'consultation-service', 'index.js'),
      'utf8'
    );
    const viewSrc = fs.readFileSync(
      path.join(__dirname, '..', 'src', 'views', 'partials', 'consultation.ejs'),
      'utf8'
    );

    const svcMatches = [...svcSrc.matchAll(/\{\s*id:\s*'([^']+)',\s*label:\s*'([^']+)'/g)].map(
      (m) => `${m[1]}:${m[2]}`
    );
    const viewMatches = [
      ...viewSrc.matchAll(/name="practice_area"[^>]*value="([^"]+)"[^>]*>\s*<span>([^<]+)<\/span>/g)
    ].map((m) => `${m[1]}:${m[2].replace(/&amp;/g, '&').trim()}`);

    assert.deepEqual(viewMatches, svcMatches, 'Practice area labels diverge between API and UI');
  });

  test('5.5 app.js checks response.ok on consultation & callback submission instead of swallowing HTTP 400/500', () => {
    const appJs = fs.readFileSync(path.join(__dirname, '..', 'src', 'public', 'js', 'app.js'), 'utf8');
    // Look at setupHeroCallbackSubmission and setupConsultationSubmission
    const callbackBlock = appJs.slice(appJs.indexOf('setupHeroCallbackSubmission'));
    assert.match(
      callbackBlock,
      /response\.ok|!res\.ok/,
      'setupHeroCallbackSubmission does not check response.ok and falsely shows Callback Queued on 400/500'
    );
    const consultBlock = appJs.slice(
      appJs.indexOf('setupConsultationSubmission'),
      appJs.indexOf('setupHeroCallbackSubmission')
    );
    assert.match(
      consultBlock,
      /!\s*response\.ok|else\s*\{[\s\S]*show/,
      'setupConsultationSubmission swallows non-OK HTTP responses and still calls showConsultationSuccess'
    );
  });

  test('5.6 Client compliance.js executes cleanly in simulated browser DOM across edge dates', () => {
    const code = fs.readFileSync(path.join(__dirname, '..', 'src', 'public', 'js', 'compliance.js'), 'utf8');
    const elements = new Map();
    const makeEl = (id = '') => ({
      id,
      className: '',
      dataset: {},
      style: {},
      hidden: false,
      textContent: '',
      value: 0,
      attributes: {},
      children: [],
      setAttribute(k, v) { this.attributes[k] = v; },
      getAttribute(k) { return this.attributes[k]; },
      append(...args) { this.children.push(...args); },
      appendChild(a) { this.children.push(a); },
      replaceChildren(...args) { this.children = args; },
      addEventListener() {},
      scrollIntoView() {},
      querySelectorAll() { return []; },
      classList: { add() {}, remove() {}, toggle() {} }
    });

    const ids = [
      'realtimeLiveClock', 'calendarMonthYearTitle', 'calendarViewingSubtitle',
      'calendarDaysGrid', 'deadlinesGrid', 'radarSelectedDateLabel', 'radarQuarterBadge',
      'radarCriticalCount', 'radarUpcomingCount', 'radarOpenCount',
      'radarCriticalProgress', 'radarUpcomingProgress', 'radarOpenProgress',
      'filterCountAll', 'filterCountCritical', 'filterCountUpcoming', 'filterCountOpen',
      'radarNextDeadlineTitle', 'radarNextDeadlineTime', 'radarNextActionBtn',
      'toggleCalendarBtn', 'calPrevBtn', 'calTodayBtn', 'calNextBtn', 'deadlineFilters'
    ];
    ids.forEach((id) => elements.set(id, makeEl(id)));

    const sandbox = {
      window: {},
      document: {
        readyState: 'complete',
        getElementById: (id) => elements.get(id) || null,
        querySelector: () => null,
        querySelectorAll: () => [],
        createElement: () => makeEl(),
        createTextNode: (t) => ({ textContent: t }),
        addEventListener() {}
      },
      setInterval: () => 1,
      Event: function Event(t) { this.type = t; },
      Date, Array, Number, String, Math, Boolean
    };
    sandbox.window = sandbox;

    vm.runInNewContext(code, sandbox);
    assert.equal(typeof sandbox.window.setComplianceItems, 'function');
    assert.equal(elements.get('deadlinesGrid').children.length, 4);

    // Edge case: set empty array should not wipe items, valid custom items should update count
    sandbox.window.setComplianceItems([]);
    assert.equal(elements.get('deadlinesGrid').children.length, 4);

    sandbox.window.setComplianceItems([
      {
        id: 'custom-1',
        dueDay: 11,
        frequency: 'monthly',
        fixedTitle: 'GSTR-1',
        displayDate: '11th Monthly',
        desc: 'Test',
        penalty: 'None',
        actionText: 'File',
        practiceArea: 'gst'
      }
    ]);
    assert.equal(elements.get('deadlinesGrid').children.length, 1);
  });

  test('5.7 Build outputs (dist/ and root) are strictly synced with src/', () => {
    const pairs = [
      ['src/public/css/styles.css', 'dist/css/styles.css'],
      ['src/public/css/styles.css', 'css/styles.css'],
      ['src/public/js/app.js', 'dist/js/app.js'],
      ['src/public/js/app.js', 'js/app.js'],
      ['src/public/js/compliance.js', 'dist/js/compliance.js'],
      ['src/public/js/consultation.js', 'dist/js/consultation.js'],
      ['src/public/js/drawer.js', 'dist/js/drawer.js'],
      ['dist/index.html', 'index.html']
    ];
    const root = path.join(__dirname, '..');
    for (const [a, b] of pairs) {
      const ca = fs.readFileSync(path.join(root, a), 'utf8');
      const cb = fs.readFileSync(path.join(root, b), 'utf8');
      assert.equal(ca, cb, `Out of sync: ${a} !== ${b}`);
    }
  });
});
