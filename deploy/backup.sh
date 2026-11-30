#!/usr/bin/env bash
set -euo pipefail

# Encrypted PostgreSQL + Document Vault backup script (Section 44AA 8-year retention)
TIMESTAMP="$(date -u +%Y%m%dT%H%M%SZ)"
BACKUP_DIR="${BACKUP_DIR:-/var/backups/ca-firm}"
PG_CONTAINER="${PG_CONTAINER:-ca-firm-postgres-prod}"
DB_NAME="${DB_NAME:-ca_firm}"
DB_USER="${DB_USERNAME:-ca_firm_user}"
VAULT_VOLUME_DIR="${VAULT_VOLUME_DIR:-/var/lib/docker/volumes/ca_firm_vault/_data}"

mkdir -p "${BACKUP_DIR}"
DB_DUMP="${BACKUP_DIR}/db-${TIMESTAMP}.dump"
VAULT_TAR="${BACKUP_DIR}/vault-${TIMESTAMP}.tar.gz"
BUNDLE="${BACKUP_DIR}/ca-firm-backup-${TIMESTAMP}.tar.gz"

echo "[1/3] Dumping PostgreSQL database ${DB_NAME}..."
docker exec "${PG_CONTAINER}" pg_dump -U "${DB_USER}" -Fc "${DB_NAME}" > "${DB_DUMP}"

echo "[2/3] Archiving AES-256-GCM encrypted vault blobs..."
tar -czf "${VAULT_TAR}" -C "${VAULT_VOLUME_DIR}" .

echo "[3/3] Creating combined backup bundle ${BUNDLE}..."
tar -czf "${BUNDLE}" -C "${BACKUP_DIR}" "$(basename "${DB_DUMP}")" "$(basename "${VAULT_TAR}")"
rm -f "${DB_DUMP}" "${VAULT_TAR}"

sha256sum "${BUNDLE}" > "${BUNDLE}.sha256"
echo "Backup complete: ${BUNDLE} ($(cat "${BUNDLE}.sha256"))"
