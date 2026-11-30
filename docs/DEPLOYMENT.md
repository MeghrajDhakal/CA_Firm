# Production Deployment & Proxy Configuration Guide

This runbook documents production reverse-proxy networking, rate limiting, authentication configuration, and Cloudflare vs. direct TLS modes for the **D Bhattarai & Co Platform** (`dbhattarai-firm-platform`).

---

## 1. Real Visitor IP Resolution Architecture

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
- The legacy `TRUST_CLOUDFLARE_HEADER` setting has been removed; Cloudflare proxy trust belongs strictly at the Nginx perimeter (`ngx_http_realip_module`), never after Tomcat has already rewritten `remoteAddr`.

---

## 2. Nginx Modes: Direct TLS vs. Cloudflare Proxy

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

## 3. Rate Limiting & Distributed Guessing Protection

1. **Nginx Edge (`deploy/nginx.conf`):**
   - Uses a `map $request_method $portal_auth_limit_key` mapping `POST` to `$binary_remote_addr` and `default ""` so `limit_req zone=portal_auth burst=10 nodelay` (`10r/m`, HTTP `429`) shields `POST /portal/login` and `POST /portal/mfa` without counting normal `GET` page loads.
2. **Application Reserve-and-Refund Auth Limiter (`AuthRateLimitFilter`):**
   - Atomically reserves budget BEFORE authentication runs and refunds/resets cleanly on success (or mid-request aborts), preventing concurrent burst races while leaving valid logins untouched.
   - Configurable keys in `application.yml`:
     - `app.rate-limit.auth.user-ip-capacity` (`AUTH_RATE_LIMIT_USER_IP`, default `5`)
     - `app.rate-limit.auth.ip-capacity` (`AUTH_RATE_LIMIT_IP`, default `30`)
     - `app.rate-limit.auth.window-seconds` (`AUTH_RATE_WINDOW_SECONDS`, default `900` = 15 minutes)
     - `app.rate-limit.auth.username-global-capacity` (`AUTH_RATE_LIMIT_USERNAME_GLOBAL`, default `20`)
     - `app.rate-limit.auth.username-global-window-seconds` (`AUTH_RATE_WINDOW_USERNAME_GLOBAL_SECONDS`, default `900`)
     - `app.rate-limit.auth.username-global-max-delay-ms` (`AUTH_RATE_LIMIT_USERNAME_MAX_DELAY_MS`, default `3000`)
   - Exceeding the global per-username failure threshold emits one `AUTH_DISTRIBUTED_GUESSING_SUSPECTED` audit event and one non-PII admin `NotificationOutbox` alert per window and introduces progressive virtual-thread delay up to `username-global-max-delay-ms` without hard-locking the user out.
3. **Public Consultation / AI Endpoints:**
   - `PUBLIC_POST_RATE_LIMIT` (`5` requests / `600s` window) via `PublicPostRateLimitFilter`.

---

## 4. Credential Lifecycle & MFA Recovery Operations

- **Temporary Passwords & First-Time MFA Enrollment Window:** New admin-provisioned accounts and admin password resets issue temporary credentials with `must_change_password = true`, `TEMP_PASSWORD_TTL_HOURS` (default `24h`), and matching `mfa_enrollment_expires_at`. Already-MFA-enrolled users must pass MFA **before** changing a reset temporary password; brand-new un-enrolled users rotate their temporary password **before** enrolling MFA. Accounts that have never signed in are flagged `"Never signed in"` / `"Never signed in (expired)"` in Team Management without auto-disabling.
- **MFA Recovery:** Completing MFA enrollment issues **10 single-use recovery codes** shown once and stored salted+peppered (HMAC-SHA256). Users can regenerate codes with a valid current TOTP code via `POST /api/portal/mfa/recovery-codes/regenerate`.
- **Admin Reset:** Admins can reset another staff user's MFA via `POST /api/portal/users/{id}/mfa/reset`, invalidating active sessions and forcing re-enrollment at next sign-in. Self-reset requires a valid TOTP or recovery code.
- **Backups & Encryption Keys:** See [`docs/BACKUP_AND_RETENTION.md`](./BACKUP_AND_RETENTION.md) for Sec 44AA vault retention and AES-256-GCM key rotation.
