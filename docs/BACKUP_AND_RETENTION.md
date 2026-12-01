# Backup, Key Custody, Retention & Key Rotation Runbook

This runbook documents statutory retention rules, offline cryptographic key custody, encrypted PostgreSQL + document vault backups (`deploy/backup.sh`), disaster recovery (`deploy/restore.sh` & `deploy/restore-drill.sh`), zero-downtime AES key rotation (`--app.rotate-keys=true`), and audit log retention/export for the **D Bhattarai & Co Platform**.

---

## 1. Statutory Retention & Key Custody Policy

### Retention Windows
- **Income Tax Act Sec 44AA / Companies Act Sec 128:** Financial records, tax audit workpapers, UDIN registry records, invoices, and AES-encrypted vault documents must be retained for at least **8 years** (`2922` days; longer for pending assessments).
- **Daily Operational Backups:** Retained on disk & offsite for **35 days** (`BACKUP_DAILY_RETENTION_DAYS=35`, hard minimum floor of 35 days enforced by `deploy/backup.sh`).
- **Monthly Statutory Anchors:** Promoted automatically on the 1st of each UTC month (or when missing for the current `YYYYMM`) and retained for **8 years** (`BACKUP_MONTHLY_RETENTION_DAYS=2922`).
- **CERT-In Audit Log Retention:** Security events in `audit_events` must remain queryable online for at least **180 days**, with **no delete endpoints** in the application, plus long-term inclusion in every encrypted PostgreSQL dump (daily 35d / monthly 8yr). Monthly backups capture the complete `audit_events`, `users`, `mfa_recovery_codes`, `clients`, `tasks`, `invoices`, `engagements`, `udin_records`, `vault_documents`, and `notification_outbox` tables.

### CRITICAL KEY CUSTODY RULES
1. **Separate Encryption Keys from Data Backups:** Client PII in PostgreSQL and every blob in `/var/lib/ca-firm/vault` are encrypted with AES-256-GCM (`v1:...`, `DBENC\0...`). **NEVER store `APP_PII_ENCRYPTION_KEY`, `APP_PII_KEY_RING`, `APP_HMAC_PEPPER`, `.env`, or the `age` private identity key (`AGE-SECRET-KEY-...`) inside the backup directory or backup archive.**
2. **Public vs. Private `age` Keys:**
   - Generate offline on a secure admin workstation:
     ```bash
     age-keygen -o ca-firm-backup-identity.txt
     # Inspect public key line (# public key: age1...)
     ```
   - Store **ONLY the public recipient key (`age1...`)** on the production server in `BACKUP_AGE_RECIPIENT`.
   - Keep `ca-firm-backup-identity.txt` offline in hardware/vault secret storage (alongside `APP_PII_KEY_RING` and `APP_HMAC_PEPPER`). Losing either the `age` identity key or the AES key ring renders backups unrecoverable.

---

## 2. Encrypted Backups (`deploy/backup.sh`)

### Production Execution
```bash
export BACKUP_AGE_RECIPIENT="age1yourpublicrecipientkeyhere..."
export BACKUP_DIR="/var/backups/ca-firm"
export BACKUP_RCLONE_REMOTE="offsite-b2:ca-firm-prod-backups"   # Optional offsite WORM / Object Lock bucket
./deploy/backup.sh
```

What `deploy/backup.sh` does:
1. Refuses to create an unencrypted archive unless `BACKUP_ALLOW_UNENCRYPTED=true` (local dev only) and rejects accidental private keys passed as `BACKUP_AGE_RECIPIENT`.
2. Dumps the entire PostgreSQL database in custom binary format (`pg_dump -Fc`) including `users`, `mfa_recovery_codes`, `audit_events`, `vault_documents`, and all domain tables.
3. Archives encrypted vault blobs from `VAULT_VOLUME_DIR` (explicitly excluding `.last-backup-timestamp`, `*.agekey`, and `.env*`).
4. Packages DB + vault tars and encrypts with `age -r "$BACKUP_AGE_RECIPIENT"` to `${BACKUP_DIR}/daily/ca-firm-backup-<ts>.tar.gz.age`, writing a `.sha256` checksum sidecar.
5. Promotes a copy to `${BACKUP_DIR}/monthly/` on the 1st of the month (or if missing for `YYYYMM`).
6. If `BACKUP_RCLONE_REMOTE` is configured, uploads both bundle & `.sha256` and verifies the remote SHA-256 digest before continuing.
7. Prunes `daily/` archives older than `BACKUP_DAILY_RETENTION_DAYS` (never `< 35` days) and `monthly/` archives older than `BACKUP_MONTHLY_RETENTION_DAYS` (`>= 2922` days).
8. Writes the completion UTC timestamp to `BACKUP_STATUS_FILE` (`/var/lib/ca-firm/vault/.last-backup-timestamp`) surfaced to admins via `GET /api/portal/system-status`.

### Dry Run Check
Preview paths, offsite target, and files eligible for pruning without modifying disk or remote storage:
```bash
BACKUP_AGE_RECIPIENT="age1..." ./deploy/backup.sh --dry-run
```

---

## 3. Disaster Restore (`deploy/restore.sh`) & Automated Drill (`deploy/restore-drill.sh`)

### Restoring a Production Backup
Ensure target PostgreSQL (`PG_CONTAINER` or host env) is up, and ensure `APP_PII_ENCRYPTION_KEY` / `APP_PII_KEY_RING` / `APP_HMAC_PEPPER` matching the backup period are configured in the environment.

```bash
export BACKUP_AGE_IDENTITY="/secure/offline/ca-firm-backup-identity.txt"
./deploy/restore.sh /var/backups/ca-firm/daily/ca-firm-backup-20261130T020000Z.tar.gz.age
```
`deploy/restore.sh`:
1. Verifies the `.sha256` sidecar (aborts on checksum mismatch or missing sidecar).
2. Decrypts the `.age` bundle using `BACKUP_AGE_IDENTITY`.
3. Restores PostgreSQL via `pg_restore --clean --if-exists --no-owner --no-acl --exit-on-error`.
4. Restores encrypted vault blobs into `VAULT_RESTORE_DIR`.

### Automated Restore Drill (Local Staging or CI)
Run the automated drill script to spin up ephemeral source and target `pgvector/pgvector:pg17` containers, generate ephemeral keys, seed realistic encrypted client/user/recovery-code/audit-event records + a sample PDF via `DocumentVaultService`, take an encrypted backup via `deploy/backup.sh`, restore via `deploy/restore.sh`, verify exact row-count parity (`users`, `mfa_recovery_codes`, `audit_events`, `clients`, `tasks`, `vault_documents`), and decrypt the restored PDF blob byte-for-byte via `PiiCryptoService.decryptVersionedBlob(...)`:

```bash
./deploy/restore-drill.sh
```

---

## 4. Zero-Downtime Key Rotation Procedure (`v1` -> `v2`)

### Prerequisites & Architecture
All encrypted DB string columns (`clients`, `users.totp_secret`, `notification_outbox`, `engagements.notes`, `consultations`, `quick_callbacks`) and Vault blobs (`vault_documents` -> `DBENC\0<verLen><ver>`) carry an explicit version tag (`v1`, `v2`, ...).

> [!IMPORTANT]
> **Pepper Rotation Limitation:** Do **not** rotate `APP_HMAC_PEPPER` independently of a dedicated blind-index migration. `clients.pan_hmac`, `clients.phone_hmac`, `consultations.phone_hmac`, `quick_callbacks.phone_hmac`, `audit_events.ip_hash`, and `mfa_recovery_codes.code_hash` depend on `APP_HMAC_PEPPER` for equality lookups and historical IP correlation. Standard AES key rotation (`v1` -> `v2`) preserves all existing HMAC blind indexes untouched.

### Step-by-Step Rotation Runbook

1. **Take a verified pre-rotation backup** before switching keys:
   ```bash
   BACKUP_AGE_RECIPIENT="age1..." ./deploy/backup.sh
   ```
2. **Generate the new 256-bit AES key (`v2`)**:
   ```bash
   openssl rand -base64 32
   ```
3. **Update key ring environment variables & restart the web container (dual-read + write-new phase)**:
   Keep BOTH `v1` and `v2` in `APP_PII_KEY_RING`, and switch the active key version to `v2`:
   ```env
   APP_ACTIVE_KEY_VERSION=v2
   APP_PII_ENCRYPTION_KEY=<NEW_V2_BASE64_KEY>
   APP_PII_KEY_RING=v1:<OLD_V1_BASE64_KEY>,v2:<NEW_V2_BASE64_KEY>
   ```
   Verify `GET /api/portal/system-status` as an admin reports `"activeVersion": "v2"` and `"versions": ["v1", "v2"]`.
4. **Dry-run the CLI re-encryption job** (never exposed over HTTP; requires the same DB & vault volume + `v1,v2` keyring):
   ```bash
   docker compose -f docker-compose.prod.yml exec app \
     java -jar /app/app.jar \
       --spring.main.web-application-type=none \
       --app.rotate-keys=true \
       --app.key-rotation.dry-run=true \
       --app.key-rotation.batch-size=100
   ```
   Confirm log output shows expected `dbRotated` and `blobsRotated` counts (zero plaintext/PII logged).
5. **Run the live re-encryption job** (resumable & idempotent in batches):
   ```bash
   docker compose -f docker-compose.prod.yml exec app \
     java -jar /app/app.jar \
       --spring.main.web-application-type=none \
       --app.rotate-keys=true \
       --app.key-rotation.batch-size=100
   ```
   The runner iterates every encrypted table & vault blob in batches, skips rows already under `v2`, verifies decrypted vault SHA-256 before atomic overwrite, and writes a `KEY_ROTATION` record to `audit_events`.
6. **Verify idempotency (second run must report 0 rotated)**:
   Re-run step 4 (`dry-run=true`) and verify `dbRotated=0`, `blobsRotated=0`.
7. **Retire `v1` from active runtime (keep `v1` archived ONLY in offline secret custody for restoring pre-rotation historical backups!)**:
   ```env
   APP_ACTIVE_KEY_VERSION=v2
   APP_PII_ENCRYPTION_KEY=<NEW_V2_BASE64_KEY>
   APP_PII_KEY_RING=v2:<NEW_V2_BASE64_KEY>
   ```
   Restart `app` and confirm client decryption, MFA sign-in, blind-index checks, and vault downloads all succeed cleanly.
8. **Run a post-rotation backup & verification drill** so new offsite backups are re-verified under `v2`.

---

## 5. Audit Log Retention & Admin CSV Export

- **Online Retention:** Retain all `audit_events` rows online for a minimum of **180 days** (CERT-In directive compliance). The application exposes zero delete APIs for `audit_events`.
- **CSV Export:** Administrators can download UTF-8 CSV extracts filtered by IST date (`YYYY-MM-DD`) or ISO-8601 timestamp ranges:
  ```text
  GET /api/portal/audit-events/export?from=2026-01-01&to=2026-11-30
  ```
  Every export call itself appends an `AUDIT_EVENTS_EXPORTED` record to `audit_events`.
- **Long-Term Archive:** Before archiving/purging rows older than 180 days during future database maintenance (never `< 180 days`), export & verify the range via `/api/portal/audit-events/export` and ensure encrypted monthly `pg_dump` archives under Sec 44AA 8-year retention already contain the complete ledger.
