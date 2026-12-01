#!/usr/bin/env bash
set -euo pipefail

# Decrypts, checksum-verifies, and restores a CA Firm backup bundle (.tar.gz.age or .tar.gz)
# into PostgreSQL and the document vault directory.
#
# Usage:
#   BACKUP_AGE_IDENTITY=/secure/backup-key.txt ./deploy/restore.sh /path/to/ca-firm-backup-*.tar.gz.age

ALLOW_MISSING_CHECKSUM=false
BUNDLE=""

while [[ $# -gt 0 ]]; do
  case "$1" in
    --allow-missing-checksum)
      ALLOW_MISSING_CHECKSUM=true
      shift
      ;;
    --help|-h)
      cat <<'EOF'
Usage: restore.sh [--allow-missing-checksum] <bundle-path>

Environment variables:
  BACKUP_AGE_IDENTITY   Required path to age identity private key file for .age bundles
  PG_CONTAINER          Docker Postgres container name (set empty to use direct pg_restore env vars)
  DB_NAME               Target PostgreSQL database name (default: ca_firm)
  DB_USERNAME           Target PostgreSQL username (default: ca_firm_user)
  VAULT_RESTORE_DIR     Target directory for restored encrypted vault blobs (default: /var/lib/docker/volumes/ca_firm_vault/_data)
EOF
      exit 0
      ;;
    *)
      if [[ -z "${BUNDLE}" ]]; then
        BUNDLE="$1"
        shift
      else
        echo "ERROR: Unexpected argument: $1" >&2
        exit 1
      fi
      ;;
  esac
done

if [[ -z "${BUNDLE}" ]] || [[ ! -f "${BUNDLE}" ]]; then
  echo "ERROR: Backup bundle file not found: ${BUNDLE:-<missing>}" >&2
  exit 1
fi

PG_CONTAINER="${PG_CONTAINER-ca-firm-postgres-prod}"
DB_NAME="${DB_NAME:-ca_firm}"
DB_USER="${DB_USERNAME:-ca_firm_user}"
VAULT_RESTORE_DIR="${VAULT_RESTORE_DIR:-/var/lib/docker/volumes/ca_firm_vault/_data}"
BACKUP_AGE_IDENTITY="${BACKUP_AGE_IDENTITY:-}"

SHA_FILE="${BUNDLE}.sha256"
if [[ -f "${SHA_FILE}" ]]; then
  echo "[1/4] Verifying SHA-256 checksum via ${SHA_FILE}..."
  (cd "$(dirname "${BUNDLE}")" && sha256sum -c "$(basename "${SHA_FILE}")")
elif [[ "${ALLOW_MISSING_CHECKSUM}" != "true" ]]; then
  echo "ERROR: Checksum file missing: ${SHA_FILE}. Refusing unverified restore." >&2
  exit 1
else
  echo "WARNING: Proceeding without .sha256 verification due to --allow-missing-checksum." >&2
fi

STAGING_DIR="$(mktemp -d)"
cleanup() {
  rm -rf "${STAGING_DIR}"
}
trap cleanup EXIT

TAR_PATH="${BUNDLE}"
if [[ "${BUNDLE}" == *.age ]]; then
  if [[ -z "${BACKUP_AGE_IDENTITY}" ]] || [[ ! -f "${BACKUP_AGE_IDENTITY}" ]]; then
    echo "ERROR: BACKUP_AGE_IDENTITY must point to a valid age secret key file to decrypt ${BUNDLE}." >&2
    exit 1
  fi
  if ! command -v age >/dev/null 2>&1; then
    echo "ERROR: 'age' CLI is required to decrypt ${BUNDLE}." >&2
    exit 1
  fi
  echo "[2/4] Decrypting age archive..."
  TAR_PATH="${STAGING_DIR}/decrypted.tar.gz"
  age --decrypt -i "${BACKUP_AGE_IDENTITY}" -o "${TAR_PATH}" "${BUNDLE}"
else
  echo "[2/4] Bundle is unencrypted dev archive; proceeding to extract..."
fi

echo "[3/4] Extracting bundle components..."
tar --no-same-owner -xzf "${TAR_PATH}" -C "${STAGING_DIR}"

DB_DUMP="$(find "${STAGING_DIR}" -maxdepth 1 -type f -name 'db-*.dump' | head -n 1 || true)"
VAULT_TAR="$(find "${STAGING_DIR}" -maxdepth 1 -type f -name 'vault-*.tar.gz' | head -n 1 || true)"
if [[ -z "${DB_DUMP}" ]] || [[ -z "${VAULT_TAR}" ]]; then
  echo "ERROR: Bundle is missing expected db-*.dump or vault-*.tar.gz payload." >&2
  exit 1
fi

echo "[4/4] Restoring PostgreSQL database '${DB_NAME}' and vault blobs into '${VAULT_RESTORE_DIR}'..."
if [[ -n "${PG_CONTAINER}" ]]; then
  cat "${DB_DUMP}" | docker exec -i "${PG_CONTAINER}" pg_restore -U "${DB_USER}" -d "${DB_NAME}" --clean --if-exists --no-owner --no-acl --exit-on-error
else
  pg_restore -U "${DB_USER}" -d "${DB_NAME}" --clean --if-exists --no-owner --no-acl --exit-on-error "${DB_DUMP}"
fi

mkdir -p "${VAULT_RESTORE_DIR}"
tar --no-same-owner --exclude='.last-backup-timestamp' -xzf "${VAULT_TAR}" -C "${VAULT_RESTORE_DIR}"

echo "Restore complete: database=${DB_NAME}, vault=${VAULT_RESTORE_DIR}"
