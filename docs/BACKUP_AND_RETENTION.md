# Backup, Key Custody & 8-Year Retention Runbook

## 1. Statutory Retention & Key Custody
- **Income Tax Act Sec 44AA / Companies Act Sec 128:** Maintain audit workpapers, invoices, UDIN records, and vaulted client files for at least **8 years** (or 10 years for active assessments).
- **CERT-In Log Retention:** `audit_events` logs must be preserved for a minimum of **180 days**.
- **CRITICAL KEY CUSTODY:** All client PII in PostgreSQL and every blob in `/var/lib/ca-firm/vault` are encrypted with AES-256-GCM (`v1:...`). Back up `APP_PII_ENCRYPTION_KEY`, `APP_PII_KEY_RING`, and `APP_HMAC_PEPPER` in an encrypted hardware/vault secret store (separate from database backups). **Losing the encryption key renders backups unreadable.**

## 2. Automated Backup (`deploy/backup.sh`)
```bash
BACKUP_DIR=/secure/offsite/ca-firm ./deploy/backup.sh
```
Store resulting `ca-firm-backup-*.tar.gz` and `.sha256` files in immutable object storage (WORM / Object Lock) with >= 8-year lifecycle rules.

## 3. Zero-Downtime Key Rotation (`v1` -> `v2`)
1. Generate a new 32-byte key: `openssl rand -base64 32`.
2. Keep the previous key in `APP_PII_KEY_RING="v1:<OLD_B64>,v2:<NEW_B64>"` and set `APP_ACTIVE_KEY_VERSION=v2` + `APP_PII_ENCRYPTION_KEY=<NEW_B64>`.
3. Existing `v1:` rows continue decrypting automatically; new writes and re-saved rows encrypt under `v2:`. Do **not** rotate `APP_HMAC_PEPPER` independently of a blind-index rehash.

## 4. Restore Verification Drill
1. Provision target `ca-firm-postgres-prod` and restore `APP_PII_*` env vars.
2. Verify checksum: `sha256sum -c ca-firm-backup-<ts>.tar.gz.sha256`.
3. Extract bundle, restore PostgreSQL via `pg_restore -U "$DB_USERNAME" -d "$DB_NAME" --clean --if-exists db-<ts>.dump`, and restore `vault-<ts>.tar.gz` to `/var/lib/ca-firm/vault`.
4. Start application (`SPRING_PROFILES_ACTIVE=prod`) and verify `/health`, sample client decryption, and vault download integrity.

See [`docs/DEPLOYMENT.md`](./DEPLOYMENT.md) for Nginx edge configuration, Cloudflare `real_ip` setup, and auth hardening environment variables.
