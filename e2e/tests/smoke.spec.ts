import { test, expect, BrowserContext, Page, Response } from '@playwright/test';
import { generateTotpCode } from '../helpers/totp';

const ADMIN_USERNAME = process.env.E2E_BOOTSTRAP_ADMIN_USERNAME || 'e2e.partner.admin';
const ADMIN_BOOTSTRAP_PASSWORD = process.env.E2E_BOOTSTRAP_ADMIN_PASSWORD || 'E2eBootstrapPass#2026';
const ADMIN_NEW_PASSWORD = 'E2ePartnerAdminRotated#2026';

const EMP1_USERNAME = 'e2e.associate.one';
const EMP1_TEMP_PASSWORD = 'E2eEmpOneTemp#2026';
const EMP1_NEW_PASSWORD = 'E2eEmpOnePersonal#2026';

const EMP2_USERNAME = 'e2e.associate.two';
const EMP2_TEMP_PASSWORD = 'E2eEmpTwoTemp#2026';
const EMP2_NEW_PASSWORD = 'E2eEmpTwoPersonal#2026';

const TEST_AES_KEY_B64 = 'Q0FfRklSTV9FMkVfVEVTVF9BRVNfS0VZXzMyQllURVM=';
const TEST_HMAC_PEPPER = 'e2e-test-only-hmac-pepper-not-for-production';

const FORBIDDEN_RESPONSE_LEAKS = [
  ADMIN_BOOTSTRAP_PASSWORD,
  ADMIN_NEW_PASSWORD,
  EMP1_TEMP_PASSWORD,
  EMP1_NEW_PASSWORD,
  EMP2_TEMP_PASSWORD,
  EMP2_NEW_PASSWORD,
  TEST_AES_KEY_B64,
  TEST_HMAC_PEPPER,
  '{argon2}$',
  'Whitelabel Error Page',
];

interface SecurityTelemetry {
  consoleErrors: string[];
  pageErrors: string[];
  cspViolations: string[];
  leakedSecrets: string[];
}

async function attachTelemetry(context: BrowserContext, page: Page, telemetry: SecurityTelemetry): Promise<void> {
  await page.addInitScript(() => {
    (window as unknown as Record<string, unknown[]>).__e2eCspViolations = [];
    window.addEventListener('securitypolicyviolation', (event: SecurityPolicyViolationEvent) => {
      (window as unknown as Record<string, string[]>).__e2eCspViolations.push(
        `${event.violatedDirective}:${event.blockedURI || event.effectiveDirective}`
      );
    });
  });

  page.on('console', (msg) => {
    if (msg.type() === 'error') {
      telemetry.consoleErrors.push(msg.text());
    }
  });

  page.on('pageerror', (err) => {
    telemetry.pageErrors.push(err.message);
  });

  page.on('response', async (response: Response) => {
    const contentType = response.headers()['content-type'] || '';
    if (!contentType.includes('text/html') && !contentType.includes('application/json') && !contentType.includes('text/csv')) {
      return;
    }
    const status = response.status();
    if (status >= 300 && status < 400) {
      return;
    }
    try {
      const body = await response.text();
      for (const secret of FORBIDDEN_RESPONSE_LEAKS) {
        if (body.includes(secret)) {
          telemetry.leakedSecrets.push(`${response.url()} leaked token matching prefix ${secret.slice(0, 6)}...`);
        }
      }
      if (!response.url().includes('/portal/mfa') && body.includes('otpauth://totp/')) {
        telemetry.leakedSecrets.push(`${response.url()} exposed otpauth URI outside /portal/mfa`);
      }
    } catch {
      // Ignore streamed or redirected response bodies without payload
    }
  });

  void context;
}

async function collectCspEvents(page: Page, telemetry: SecurityTelemetry): Promise<void> {
  try {
    const events = await page.evaluate(() => {
      return ((window as unknown as Record<string, string[]>).__e2eCspViolations) || [];
    });
    telemetry.cspViolations.push(...events);
  } catch {
    // Ignore if page navigated away
  }
}

async function loginThroughTempPwAndMfa(
  page: Page,
  username: string,
  tempPassword: string,
  newPassword: string,
): Promise<{ totpSecret: string; recoveryCodes: string[] }> {
  await page.goto('/portal/login');
  await expect(page.locator('#portalLoginForm')).toBeVisible();

  await page.fill('#username', username);
  await page.fill('#password', tempPassword);
  await page.click('#portalLoginSubmitBtn');

  // Forced temporary password change first (brand-new / un-enrolled account)
  await expect(page).toHaveURL(/\/portal\/change-password/);
  await page.fill('#forcedCurrentPassword', tempPassword);
  await page.fill('#forcedNewPassword', newPassword);
  await page.fill('#forcedConfirmPassword', newPassword);
  await page.click('#forcedChangePasswordBtn');

  // Forced MFA enrollment
  await expect(page).toHaveURL(/\/portal\/mfa/);
  const secretText = (await page.locator('#mfaEnrollmentSecret').textContent())?.trim() || '';
  expect(secretText.length).toBeGreaterThanOrEqual(16);

  const code = generateTotpCode(secretText);
  await page.fill('#totpCode', code);
  await page.click('#portalMfaSubmitBtn');

  // Single-use recovery codes shown ONCE
  await expect(page).toHaveURL(/\/portal\/mfa\/recovery/);
  const codeItems = page.locator('#mfaRecoveryCodesList .recovery-code-item');
  await expect(codeItems).toHaveCount(10);
  const recoveryCodes = (await codeItems.allTextContents()).map((s) => s.trim());
  expect(recoveryCodes).toHaveLength(10);

  // Refreshing the recovery page clears the one-time codes from session
  await page.reload();
  await expect(page.locator('#mfaRecoveryClearedNote')).toBeVisible();

  // Continue to portal dashboard
  await page.click('#mfaRecoveryContinueLink');
  await expect(page).toHaveURL(/\/portal\/?$/);
  await expect(page.locator('#portalCurrentUser')).toContainText(username);

  return { totpSecret: secretText, recoveryCodes };
}

test.describe('CA Firm Portal End-to-End Release Smoke Suite', () => {
  test('full staff onboarding, open pool race, session revocation, lockout recovery, and CSP telemetry', async ({ browser }) => {
    const telemetry: SecurityTelemetry = {
      consoleErrors: [],
      pageErrors: [],
      cspViolations: [],
      leakedSecrets: [],
    };

    const adminContext = await browser.newContext();
    const emp1Context = await browser.newContext();
    const emp2Context = await browser.newContext();

    const adminPage = await adminContext.newPage();
    const emp1Page = await emp1Context.newPage();
    const emp2Page = await emp2Context.newPage();

    await attachTelemetry(adminContext, adminPage, telemetry);
    await attachTelemetry(emp1Context, emp1Page, telemetry);
    await attachTelemetry(emp2Context, emp2Page, telemetry);

    try {
      // 1. Admin signs in -> forced password change -> forced MFA enrollment -> recovery codes shown once -> dashboard
      const adminAuth = await loginThroughTempPwAndMfa(
        adminPage,
        ADMIN_USERNAME,
        ADMIN_BOOTSTRAP_PASSWORD,
        ADMIN_NEW_PASSWORD,
      );
      void adminAuth;
      await expect(adminPage.locator('#portalAdminSection')).toBeVisible();
      await expect(adminPage.locator('#employeeTaskWorkspace')).toHaveCount(0);

      // Verify CSP header contains nonce and no unsafe-inline script-src
      const dashRes = await adminPage.goto('/portal');
      expect(dashRes).not.toBeNull();
      const cspHeader = dashRes?.headers()['content-security-policy'] || '';
      expect(cspHeader).toContain("script-src 'self' 'nonce-");
      expect(cspHeader).not.toContain("script-src 'self' 'unsafe-inline'");

      // 2. Admin creates two employees (temporary password) and two clients' worth of tasks (assigned + open pool)
      // Create Employee 1
      await adminPage.fill('#newStaffUsername', EMP1_USERNAME);
      await adminPage.fill('#newStaffFullName', 'E2E Associate One');
      await adminPage.selectOption('#newStaffRole', 'EMPLOYEE');
      await adminPage.fill('#newStaffPassword', EMP1_TEMP_PASSWORD);
      await adminPage.click('#createStaffSubmitBtn');
      await expect(adminPage.locator('#portalAlertBanner')).toContainText(EMP1_USERNAME);

      // Create Employee 2 (used for pool contention + lockout recovery)
      await adminPage.fill('#newStaffUsername', EMP2_USERNAME);
      await adminPage.fill('#newStaffFullName', 'E2E Associate Two');
      await adminPage.selectOption('#newStaffRole', 'EMPLOYEE');
      await adminPage.fill('#newStaffPassword', EMP2_TEMP_PASSWORD);
      await adminPage.click('#createStaffSubmitBtn');
      await expect(adminPage.locator('#portalAlertBanner')).toContainText(EMP2_USERNAME);

      // Create Client A & Client B via Admin UI form
      await adminPage.fill('#newClientName', 'E2E Kamakhya Logistics Pvt Ltd');
      await adminPage.fill('#newClientPhone', '+91 98640 20001');
      await adminPage.fill('#newClientPan', 'AAACE2001A');
      await adminPage.selectOption('#newClientHub', 'guwahati');
      await adminPage.click('#createClientSubmitBtn');
      await expect(adminPage.locator('#portalAlertBanner')).toContainText('E2E Kamakhya Logistics Pvt Ltd');

      await adminPage.fill('#newClientName', 'E2E Arunachal Timbers LLP');
      await adminPage.fill('#newClientPhone', '+91 98640 20002');
      await adminPage.fill('#newClientPan', 'AABFE2002B');
      await adminPage.selectOption('#newClientHub', 'naharlagun');
      await adminPage.click('#createClientSubmitBtn');
      await expect(adminPage.locator('#portalAlertBanner')).toContainText('E2E Arunachal Timbers LLP');

      // Find option values for created clients & Employee 1
      const clientAVal = await adminPage.locator('#createTaskClientId option', { hasText: 'E2E Kamakhya Logistics Pvt Ltd' }).getAttribute('value');
      const clientBVal = await adminPage.locator('#createTaskClientId option', { hasText: 'E2E Arunachal Timbers LLP' }).getAttribute('value');
      const emp1OptionVal = await adminPage.locator('#createTaskAssigneeId option', { hasText: EMP1_USERNAME }).getAttribute('value');
      expect(clientAVal).toBeTruthy();
      expect(clientBVal).toBeTruthy();
      expect(emp1OptionVal).toBeTruthy();

      // Client A task: assigned directly to Employee 1 (stays PENDING so Employee 1 can return an unstarted task to pool)
      await adminPage.fill('#createTaskTitle', 'E2E Client A Assigned GST Review');
      await adminPage.selectOption('#createTaskClientId', clientAVal!);
      await adminPage.selectOption('#createTaskAssigneeId', emp1OptionVal!);
      await adminPage.fill('#createTaskDeadline', '2026-12-20');
      await adminPage.fill('#createTaskAmount', '15000.00');
      await adminPage.click('#createTaskSubmitBtn');
      await expect(adminPage.locator('#portalAlertBanner')).toContainText('E2E Client A Assigned GST Review');

      // Client B task: left in open pool
      await adminPage.fill('#createTaskTitle', 'E2E Client B Open Pool Tax Audit');
      await adminPage.selectOption('#createTaskClientId', clientBVal!);
      await adminPage.selectOption('#createTaskAssigneeId', '');
      await adminPage.fill('#createTaskDeadline', '2026-12-22');
      await adminPage.fill('#createTaskAmount', '28000.00');
      await adminPage.click('#createTaskSubmitBtn');
      await expect(adminPage.locator('#portalAlertBanner')).toContainText('E2E Client B Open Pool Tax Audit');

      // 3. Employee 1 & Employee 2 sign in -> forced password change -> MFA enrollment -> dashboard sees pool & assigned
      const emp1Auth = await loginThroughTempPwAndMfa(
        emp1Page,
        EMP1_USERNAME,
        EMP1_TEMP_PASSWORD,
        EMP1_NEW_PASSWORD,
      );
      const emp2Auth = await loginThroughTempPwAndMfa(
        emp2Page,
        EMP2_USERNAME,
        EMP2_TEMP_PASSWORD,
        EMP2_NEW_PASSWORD,
      );
      void emp1Auth;

      await expect(emp1Page.locator('#openPoolContainer')).toContainText('E2E Client B Open Pool Tax Audit');
      await expect(emp1Page.locator('#myTasksContainer')).toContainText('E2E Client A Assigned GST Review');
      // Employee 2 also sees the open pool task before Employee 1 claims it
      await expect(emp2Page.locator('#openPoolContainer')).toContainText('E2E Client B Open Pool Tax Audit');

      // 4. Employee 1 claims pool task; Employee 2 tries to take the same stale row and gets friendly "already taken"
      const emp1PoolRow = emp1Page.locator('#openPoolContainer tr', { hasText: 'E2E Client B Open Pool Tax Audit' });
      await emp1PoolRow.locator('button[data-claim-task-id]').click();
      await expect(emp1Page.locator('#portalAlertBanner')).toContainText('Claimed "E2E Client B Open Pool Tax Audit"');
      await expect(emp1Page.locator('#myTasksContainer')).toContainText('E2E Client B Open Pool Tax Audit');

      // Employee 2 clicks Claim before refreshing -> backend returns 409 "Task is already taken by someone else"
      const emp2StalePoolRow = emp2Page.locator('#openPoolContainer tr', { hasText: 'E2E Client B Open Pool Tax Audit' });
      await emp2StalePoolRow.locator('button[data-claim-task-id]').click();
      await expect(emp2Page.locator('#portalAlertBanner')).toContainText('already taken');

      // Employee 1 marks claimed pool task status to IN_PROGRESS
      const emp1ClaimedRow = emp1Page.locator('#myTasksContainer tr', { hasText: 'E2E Client B Open Pool Tax Audit' });
      await emp1ClaimedRow.locator('select[aria-label="Task workflow status"]').selectOption('IN_PROGRESS');
      await expect(emp1Page.locator('#portalAlertBanner')).toContainText('to IN_PROGRESS');

      // Employee 1 returns unstarted PENDING task (Client A Assigned) back to the open pool
      const emp1PendingRow = emp1Page.locator('#myTasksContainer tr', { hasText: 'E2E Client A Assigned GST Review' });
      await emp1PendingRow.locator('button[data-release-task-id]').click();
      await expect(emp1Page.locator('#portalAlertBanner')).toContainText('Returned "E2E Client A Assigned GST Review" to the open pool');
      await expect(emp1Page.locator('#openPoolContainer')).toContainText('E2E Client A Assigned GST Review');

      // 5. Admin reassigns Client B task away, disables Employee 1, and Employee 1's open session is rejected
      await adminPage.click('#refreshAdminTasksBtn');
      const adminTaskRow = adminPage.locator('#adminTasksContainer tr', { hasText: 'E2E Client B Open Pool Tax Audit' });
      const emp2OptionVal = await adminPage.locator('#createTaskAssigneeId option', { hasText: EMP2_USERNAME }).getAttribute('value');
      await adminTaskRow.locator('select[aria-label^="Assignee for task "]').selectOption(emp2OptionVal!);
      await adminTaskRow.locator('button', { hasText: 'Save' }).click();
      await expect(adminPage.locator('#portalAlertBanner')).toContainText(EMP2_USERNAME);

      // Admin disables Employee 1
      const emp1TeamRow = adminPage.locator('#teamUsersContainer tr', { hasText: EMP1_USERNAME });
      await emp1TeamRow.locator('button[data-toggle-user-id]').click();
      await expect(adminPage.locator('#portalAlertBanner')).toContainText(`Updated ${EMP1_USERNAME} -> Disabled`);

      // Employee 1's existing session must be rejected immediately on its next request
      await emp1Page.reload();
      await expect(emp1Page).toHaveURL(/\/portal\/login\?disabled/);

      // 6. Login lockout: 6 wrong passwords -> 429 message shown; wait lowered window -> valid login works
      const lockoutContext = await browser.newContext();
      const lockoutPage = await lockoutContext.newPage();
      await attachTelemetry(lockoutContext, lockoutPage, telemetry);

      // Note: rate-limit intentionally causes HTTP 429 on 6th attempt -> ignore status resource console noise if Chromium logs 429
      for (let attempt = 1; attempt <= 5; attempt++) {
        await lockoutPage.goto('/portal/login');
        await lockoutPage.fill('#username', EMP2_USERNAME);
        await lockoutPage.fill('#password', `WrongPasswordAttempt#${attempt}`);
        await lockoutPage.click('#portalLoginSubmitBtn');
        await expect(lockoutPage).toHaveURL(/\/portal\/login\?error/);
      }

      // 6th failed attempt triggers HTTP 429 lockout
      await lockoutPage.goto('/portal/login');
      await lockoutPage.fill('#username', EMP2_USERNAME);
      await lockoutPage.fill('#password', 'WrongPasswordAttempt#6');
      const [rateLimitedResponse] = await Promise.all([
        lockoutPage.waitForResponse((res) => res.url().includes('/portal/login') && res.request().method() === 'POST'),
        lockoutPage.click('#portalLoginSubmitBtn'),
      ]);
      expect(rateLimitedResponse.status()).toBe(429);
      await expect(lockoutPage.locator('body')).toContainText('Too many failed authentication attempts');

      // Wait past configured E2E_RATE_WINDOW_SECONDS=4 and sign in with valid credentials from same browser
      await lockoutPage.waitForTimeout(4500);
      await lockoutPage.goto('/portal/login');
      await lockoutPage.fill('#username', EMP2_USERNAME);
      await lockoutPage.fill('#password', EMP2_NEW_PASSWORD);
      await lockoutPage.click('#portalLoginSubmitBtn');
      await expect(lockoutPage).toHaveURL(/\/portal\/mfa/);
      await lockoutPage.fill('#totpCode', generateTotpCode(emp2Auth.totpSecret));
      await lockoutPage.click('#portalMfaSubmitBtn');
      await expect(lockoutPage).toHaveURL(/\/portal\/?$/);
      await expect(lockoutPage.locator('#portalCurrentUser')).toContainText(EMP2_USERNAME);

      await collectCspEvents(lockoutPage, telemetry);
      await lockoutContext.close();

      // 7. Collect CSP telemetry from all pages & assert zero CSP violations, zero JS errors, and zero leaked secrets
      await collectCspEvents(adminPage, telemetry);
      await collectCspEvents(emp1Page, telemetry);
      await collectCspEvents(emp2Page, telemetry);

      expect(telemetry.cspViolations).toEqual([]);
      expect(telemetry.pageErrors).toEqual([]);
      expect(telemetry.leakedSecrets).toEqual([]);
      // Filter expected browser HTTP 409 / 429 network console entries from deliberate negative tests
      const unexpectedConsoleErrors = telemetry.consoleErrors.filter(
        (msg) => !msg.includes('status of 409') && !msg.includes('status of 429'),
      );
      expect(unexpectedConsoleErrors).toEqual([]);
    } finally {
      await adminContext.close();
      await emp1Context.close();
      await emp2Context.close();
    }
  });
});
