#!/usr/bin/env bash
set -euo pipefail

# Encrypted PostgreSQL + Document Vault backup script (Section 44AA 8-year & 35-day daily retention).
# Usage:
#   BACKUP_AGE_RECIPIENT="age1..." ./deploy/backup.sh [--dry-run]

DRY_RUN=false
for arg in "$@"; do
  case "${arg}" in
    --dry-run|-n)
      DRY_RUN=true
      ;;
    --help|-h)
      cat <<'EOF'
Usage: backup.sh [--dry-run]

Environment variables:
  BACKUP_AGE_RECIPIENT         Required age public key (age1...) unless BACKUP_ALLOW_UNENCRYPTED=true
  BACKUP_ALLOW_UNENCRYPTED     Set "true" ONLY for local dev unencrypted archives (default: false)
  BACKUP_DIR                   Target backup root directory (default: /var/backups/ca-firm)
  BACKUP_DAILY_RETENTION_DAYS  Daily retention days >= 35 (default: 35)
  BACKUP_MONTHLY_RETENTION_DAYS Monthly retention days >= 2922 (default: 2922 = 8 years Sec 44AA)
  BACKUP_PROMOTE_MONTHLY       Set "true" to always also copy to monthly/ (default: auto on 1st of month or missing YYYYMM)
  BACKUP_RCLONE_REMOTE         Optional rclone remote destination (e.g. "offsite:ca-firm-backups")
  BACKUP_STATUS_FILE           Marker file updated with UTC timestamp on success (default: <VAULT_VOLUME_DIR>/.last-backup-timestamp)
  PG_CONTAINER                 Docker Postgres container name (set empty to use direct pg_dump env vars)
  DB_NAME                      Database name (default: ca_firm)
  DB_USERNAME                  Database user (default: ca_firm_user)
  VAULT_VOLUME_DIR             Host vault directory (default: /var/lib/docker/volumes/ca_firm_vault/_data)
EOF
      exit 0
      ;;
    *)
      echo "ERROR: Unknown argument: ${arg}" >&2
      exit 1
      ;;
  esac
done

TIMESTAMP="$(date -u +%Y%m%dT%H%M%SZ)"
MONTH_PREFIX="$(date -u +%Y%m)"
DAY_OF_MONTH="$(date -u +%d)"

BACKUP_DIR="${BACKUP_DIR:-/var/backups/ca-firm}"
DAILY_DIR="${BACKUP_DIR}/daily"
MONTHLY_DIR="${BACKUP_DIR}/monthly"

PG_CONTAINER="${PG_CONTAINER-ca-firm-postgres-prod}"
DB_NAME="${DB_NAME:-ca_firm}"
DB_USER="${DB_USERNAME:-ca_firm_user}"
VAULT_VOLUME_DIR="${VAULT_VOLUME_DIR:-/var/lib/docker/volumes/ca_firm_vault/_data}"

BACKUP_AGE_RECIPIENT="${BACKUP_AGE_RECIPIENT:-}"
BACKUP_ALLOW_UNENCRYPTED="${BACKUP_ALLOW_UNENCRYPTED:-false}"
BACKUP_RCLONE_REMOTE="${BACKUP_RCLONE_REMOTE:-}"
BACKUP_PROMOTE_MONTHLY="${BACKUP_PROMOTE_MONTHLY:-auto}"
BACKUP_STATUS_FILE="${BACKUP_STATUS_FILE:-${VAULT_VOLUME_DIR}/.last-backup-timestamp}"

DAILY_RETENTION_DAYS="${BACKUP_DAILY_RETENTION_DAYS:-35}"
MONTHLY_RETENTION_DAYS="${BACKUP_MONTHLY_RETENTION_DAYS:-2922}"

if ! [[ "${DAILY_RETENTION_DAYS}" =~ ^[0-9]+$ ]] || (( DAILY_RETENTION_DAYS < 35 )); then
  echo "ERROR: BACKUP_DAILY_RETENTION_DAYS (${DAILY_RETENTION_DAYS}) must be an integer >= 35 days." >&2
  exit 1
fi
if ! [[ "${MONTHLY_RETENTION_DAYS}" =~ ^[0-9]+$ ]] || (( MONTHLY_RETENTION_DAYS < DAILY_RETENTION_DAYS )); then
  echo "ERROR: BACKUP_MONTHLY_RETENTION_DAYS (${MONTHLY_RETENTION_DAYS}) must be >= daily retention (${DAILY_RETENTION_DAYS})." >&2
  exit 1
fi

if [[ -z "${BACKUP_AGE_RECIPIENT}" ]]; then
  if [[ "${BACKUP_ALLOW_UNENCRYPTED}" != "true" ]]; then
    echo "ERROR: BACKUP_AGE_RECIPIENT must be set to an age public key (e.g. age1...). Set BACKUP_ALLOW_UNENCRYPTED=true only for local dev." >&2
    exit 1
  fi
  echo "WARNING: BACKUP_ALLOW_UNENCRYPTED=true set; creating UNENCRYPTED dev archive." >&2
else
  if [[ "${BACKUP_AGE_RECIPIENT}" == AGE-SECRET-KEY-* ]]; then
    echo "ERROR: BACKUP_AGE_RECIPIENT must be the PUBLIC age recipient (age1...), never the secret key." >&2
    exit 1
  fi
  if ! command -v age >/dev/null 2>&1; then
    echo "ERROR: 'age' CLI is required for encrypted backups." >&2
    exit 1
  fi
fi

if [[ -n "${BACKUP_RCLONE_REMOTE}" ]] && ! command -v rclone >/dev/null 2>&1; then
  echo "ERROR: BACKUP_RCLONE_REMOTE is configured but 'rclone' CLI was not found." >&2
  exit 1
fi

if [[ ! -d "${VAULT_VOLUME_DIR}" ]] && [[ "${DRY_RUN}" != "true" ]]; then
  echo "ERROR: Vault directory not found: ${VAULT_VOLUME_DIR}" >&2
  exit 1
fi

if [[ "${DRY_RUN}" == "true" ]]; then
  EXT="tar.gz.age"
  [[ -z "${BACKUP_AGE_RECIPIENT}" ]] && EXT="tar.gz"
  echo "[DRY-RUN] Mode enabled — no database dump, encryption write, offsite upload, or deletion will occur."
  echo "[DRY-RUN] Source DB: container='${PG_CONTAINER:-<direct>}' db='${DB_NAME}' user='${DB_USER}'"
  echo "[DRY-RUN] Source vault dir: ${VAULT_VOLUME_DIR}"
  echo "[DRY-RUN] Planned daily artifact: ${DAILY_DIR}/ca-firm-backup-${TIMESTAMP}.${EXT}"
  echo "[DRY-RUN] Encryption: $([[ -n "${BACKUP_AGE_RECIPIENT}" ]] && echo "age (recipient configured)" || echo "UNENCRYPTED dev mode")"
  echo "[DRY-RUN] Offsite rclone target: ${BACKUP_RCLONE_REMOTE:-<disabled>}"
  if [[ -d "${DAILY_DIR}" ]]; then
    echo "[DRY-RUN] Daily backups eligible for pruning (> ${DAILY_RETENTION_DAYS} days):"
    find "${DAILY_DIR}" -maxdepth 1 -type f -name 'ca-firm-backup-*' -mtime +"${DAILY_RETENTION_DAYS}" -print || true
  fi
  if [[ -d "${MONTHLY_DIR}" ]]; then
    echo "[DRY-RUN] Monthly backups eligible for pruning (> ${MONTHLY_RETENTION_DAYS} days):"
    find "${MONTHLY_DIR}" -maxdepth 1 -type f -name 'ca-firm-backup-*' -mtime +"${MONTHLY_RETENTION_DAYS}" -print || true
  fi
  exit 0
fi

mkdir -p "${DAILY_DIR}" "${MONTHLY_DIR}"
STAGING_DIR="$(mktemp -d)"
cleanup() {
  rm -rf "${STAGING_DIR}"
}
trap cleanup EXIT

DB_DUMP_NAME="db-${TIMESTAMP}.dump"
VAULT_TAR_NAME="vault-${TIMESTAMP}.tar.gz"
PLAIN_TAR="${STAGING_DIR}/ca-firm-backup-${TIMESTAMP}.tar.gz"

echo "[1/5] Dumping PostgreSQL database '${DB_NAME}' (all tables including users, mfa_recovery_codes, audit_events)..."
if [[ -n "${PG_CONTAINER}" ]]; then
  docker exec "${PG_CONTAINER}" pg_dump -U "${DB_USER}" -Fc "${DB_NAME}" > "${STAGING_DIR}/${DB_DUMP_NAME}"
else
  pg_dump -U "${DB_USER}" -Fc "${DB_NAME}" > "${STAGING_DIR}/${DB_DUMP_NAME}"
fi

echo "[2/5] Archiving AES-256-GCM encrypted vault blobs (excluding marker/secret files)..."
tar --exclude='.last-backup-timestamp' \
    --exclude='*.agekey' \
    --exclude='.env*' \
    -czf "${STAGING_DIR}/${VAULT_TAR_NAME}" -C "${VAULT_VOLUME_DIR}" .

echo "[3/5] Packaging backup bundle (private keys and APP_PII_* are never included)..."
tar -czf "${PLAIN_TAR}" -C "${STAGING_DIR}" "${DB_DUMP_NAME}" "${VAULT_TAR_NAME}"

if [[ -n "${BACKUP_AGE_RECIPIENT}" ]]; then
  FINAL_NAME="ca-firm-backup-${TIMESTAMP}.tar.gz.age"
  FINAL_PATH="${DAILY_DIR}/${FINAL_NAME}"
  echo "[4/5] Encrypting bundle with age recipient..."
  age -r "${BACKUP_AGE_RECIPIENT}" -o "${FINAL_PATH}.tmp" "${PLAIN_TAR}"
  mv "${FINAL_PATH}.tmp" "${FINAL_PATH}"
else
  FINAL_NAME="ca-firm-backup-${TIMESTAMP}.tar.gz"
  FINAL_PATH="${DAILY_DIR}/${FINAL_NAME}"
  cp "${PLAIN_TAR}" "${FINAL_PATH}.tmp"
  mv "${FINAL_PATH}.tmp" "${FINAL_PATH}"
fi

(cd "${DAILY_DIR}" && sha256sum "${FINAL_NAME}" > "${FINAL_NAME}.sha256")
EXPECTED_SHA="$(awk '{print $1}' "${FINAL_PATH}.sha256")"
echo "Daily backup written: ${FINAL_PATH} (sha256=${EXPECTED_SHA})"

PROMOTE=false
if [[ "${BACKUP_PROMOTE_MONTHLY}" == "true" ]]; then
  PROMOTE=true
elif [[ "${BACKUP_PROMOTE_MONTHLY}" == "auto" ]]; then
  if [[ "${DAY_OF_MONTH}" == "01" ]] || ! compgen -G "${MONTHLY_DIR}/ca-firm-backup-${MONTH_PREFIX}*" >/dev/null; then
    PROMOTE=true
  fi
fi

MONTHLY_PATH=""
if [[ "${PROMOTE}" == "true" ]]; then
  MONTHLY_PATH="${MONTHLY_DIR}/${FINAL_NAME}"
  cp -p "${FINAL_PATH}" "${MONTHLY_PATH}"
  (cd "${MONTHLY_DIR}" && sha256sum "${FINAL_NAME}" > "${FINAL_NAME}.sha256")
  echo "Promoted monthly statutory anchor (8-year retention): ${MONTHLY_PATH}"
fi

upload_and_verify() {
  local local_file="$1"
  local remote_subpath="$2"
  local remote_file="${BACKUP_RCLONE_REMOTE%/}/${remote_subpath}"
  local remote_sha_file="${remote_file}.sha256"

  echo "Uploading to offsite remote ${remote_file}..."
  rclone copyto "${local_file}" "${remote_file}"
  rclone copyto "${local_file}.sha256" "${remote_sha_file}"

  local remote_hash=""
  remote_hash="$(rclone hashsum SHA-256 "${remote_file}" 2>/dev/null | awk 'NR==1 {print $1}' || true)"
  if [[ -z "${remote_hash}" ]] || [[ "${#remote_hash}" -ne 64 ]]; then
    remote_hash="$(rclone cat "${remote_file}" | sha256sum | awk '{print $1}')"
  fi

  if [[ "${remote_hash}" != "${EXPECTED_SHA}" ]]; then
    echo "ERROR: Offsite upload checksum mismatch for ${remote_file}! expected=${EXPECTED_SHA}, actual=${remote_hash}" >&2
    exit 1
  fi
  echo "Offsite checksum verified for ${remote_file} (${remote_hash})"
}

if [[ -n "${BACKUP_RCLONE_REMOTE}" ]]; then
  upload_and_verify "${FINAL_PATH}" "daily/${FINAL_NAME}"
  if [[ -n "${MONTHLY_PATH}" ]]; then
    upload_and_verify "${MONTHLY_PATH}" "monthly/${FINAL_NAME}"
  fi
fi

echo "[5/5] Pruning expired backups (never pruning anything < ${DAILY_RETENTION_DAYS} days old)..."
find "${DAILY_DIR}" -maxdepth 1 -type f -name 'ca-firm-backup-*' -mtime +"${DAILY_RETENTION_DAYS}" -delete
find "${MONTHLY_DIR}" -maxdepth 1 -type f -name 'ca-firm-backup-*' -mtime +"${MONTHLY_RETENTION_DAYS}" -delete

MARKER_PARENT="$(dirname "${BACKUP_STATUS_FILE}")"
if [[ -d "${MARKER_PARENT}" ]] && [[ -w "${MARKER_PARENT}" ]]; then
  date -u +%Y-%m-%dT%H:%M:%SZ > "${BACKUP_STATUS_FILE}.tmp"
  mv "${BACKUP_STATUS_FILE}.tmp" "${BACKUP_STATUS_FILE}"
  chmod 644 "${BACKUP_STATUS_FILE}" || true
  echo "Updated backup marker file: ${BACKUP_STATUS_FILE}"
else
  echo "WARNING: Could not write backup status marker to ${BACKUP_STATUS_FILE} (dir not writable by current user)." >&2
fi

echo "Backup complete: ${FINAL_PATH}"
