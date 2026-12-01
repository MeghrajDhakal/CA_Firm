#!/usr/bin/env bash
set -euo pipefail

# End-to-end automated backup & restore verification drill (usable in CI).
# Creates sample encrypted client, user, MFA recovery code, audit event, and encrypted PDF vault
# document via the real application code path, runs deploy/backup.sh (age encrypted), restores
# via deploy/restore.sh into a fresh Postgres container, asserts row count parity across tables
# (including users, mfa_recovery_codes, audit_events, clients, tasks, vault_documents), and
# verifies the restored vault blob decrypts byte-for-byte to the original SHA-256 checksum.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"

for cmd in docker age age-keygen sha256sum java; do
  if ! command -v "${cmd}" >/dev/null 2>&1; then
    echo "ERROR: Required tool '${cmd}' is not installed." >&2
    exit 1
  fi
done

JAR_FILE="$(find "${REPO_ROOT}/target" -maxdepth 1 -type f -name 'firm-platform-*.jar' ! -name '*.original' | head -n 1 || true)"
if [[ -z "${JAR_FILE}" ]]; then
  echo "Building application JAR first..."
  (cd "${REPO_ROOT}" && ./mvnw -B -DskipTests package)
  JAR_FILE="$(find "${REPO_ROOT}/target" -maxdepth 1 -type f -name 'firm-platform-*.jar' ! -name '*.original' | head -n 1)"
fi

WORK_DIR="$(mktemp -d)"
SRC_CONTAINER="ca-firm-drill-pg-src-$$"
DST_CONTAINER="ca-firm-drill-pg-dst-$$"

cleanup() {
  docker rm -f "${SRC_CONTAINER}" "${DST_CONTAINER}" >/dev/null 2>&1 || true
  rm -rf "${WORK_DIR}"
}
trap cleanup EXIT

VAULT_SRC="${WORK_DIR}/vault-src"
VAULT_DST="${WORK_DIR}/vault-dst"
BACKUP_ROOT="${WORK_DIR}/backups"
AGE_KEY_FILE="${WORK_DIR}/drill-age-identity.txt"
EXPECTED_PROPS="${WORK_DIR}/drill-expected.properties"

mkdir -p "${VAULT_SRC}" "${VAULT_DST}" "${BACKUP_ROOT}"
chmod 755 "${WORK_DIR}" "${VAULT_SRC}" "${VAULT_DST}"

echo "[1/7] Generating ephemeral age backup keypair + test-only AES-256 key/pepper..."
age-keygen -o "${AGE_KEY_FILE}" 2>/dev/null
AGE_RECIPIENT="$(grep '^# public key:' "${AGE_KEY_FILE}" | awk '{print $4}')"
TEST_AES_KEY_B64="$(python3 -c 'import os,base64; print(base64.b64encode(os.urandom(32)).decode())' 2>/dev/null || openssl rand -base64 32)"
TEST_HMAC_PEPPER="drill-ephemeral-hmac-pepper-$(date +%s)"

echo "[2/7] Starting source PostgreSQL container (${SRC_CONTAINER})..."
docker run -d --name "${SRC_CONTAINER}" \
  -p 127.0.0.1:0:5432 \
  -e POSTGRES_DB=ca_firm_drill \
  -e POSTGRES_USER=ca_firm_drill \
  -e POSTGRES_PASSWORD=drill-test-password \
  pgvector/pgvector:pg17 >/dev/null

SRC_PORT="$(docker port "${SRC_CONTAINER}" 5432/tcp | head -n 1 | awk -F: '{print $NF}')"
for _ in $(seq 1 30); do
  if docker exec "${SRC_CONTAINER}" pg_isready -U ca_firm_drill -d ca_firm_drill >/dev/null 2>&1; then
    break
  fi
  sleep 1
done

echo "[3/7] Seeding realistic encrypted records + vault PDF document via app code path..."
java -jar "${JAR_FILE}" \
  --spring.main.web-application-type=none \
  --app.bootstrap.enabled=false \
  --app.rotate-keys=false \
  --app.seed-restore-drill=true \
  --app.restore-drill.output-file="${EXPECTED_PROPS}" \
  --spring.datasource.url="jdbc:postgresql://127.0.0.1:${SRC_PORT}/ca_firm_drill" \
  --spring.datasource.username=ca_firm_drill \
  --spring.datasource.password=drill-test-password \
  --app.security.allow-default-dev-key=false \
  --app.security.active-key-version=v1 \
  --app.security.pii-encryption-key="${TEST_AES_KEY_B64}" \
  --app.security.pii-key-ring="v1:${TEST_AES_KEY_B64}" \
  --app.security.hmac-pepper="${TEST_HMAC_PEPPER}" \
  --app.vault.storage-dir="${VAULT_SRC}"

# shellcheck source=/dev/null
source "${EXPECTED_PROPS}"

query_count() {
  local container="$1"
  local table="$2"
  docker exec "${container}" psql -U ca_firm_drill -d ca_firm_drill -t -A -c "SELECT COUNT(*) FROM ${table};"
}

SRC_USERS="$(query_count "${SRC_CONTAINER}" users)"
SRC_RECOVERY="$(query_count "${SRC_CONTAINER}" mfa_recovery_codes)"
SRC_AUDIT="$(query_count "${SRC_CONTAINER}" audit_events)"
SRC_CLIENTS="$(query_count "${SRC_CONTAINER}" clients)"
SRC_TASKS="$(query_count "${SRC_CONTAINER}" tasks)"
SRC_VAULT="$(query_count "${SRC_CONTAINER}" vault_documents)"

echo "Source counts -> users=${SRC_USERS} recovery=${SRC_RECOVERY} audit=${SRC_AUDIT} clients=${SRC_CLIENTS} tasks=${SRC_TASKS} vault=${SRC_VAULT}"
if (( SRC_USERS < 1 || SRC_RECOVERY < 1 || SRC_AUDIT < 1 || SRC_CLIENTS < 1 || SRC_TASKS < 1 || SRC_VAULT < 1 )); then
  echo "ERROR: Seed step failed to populate all required tables!" >&2
  exit 1
fi

echo "[4/7] Running deploy/backup.sh (age encrypted)..."
BACKUP_AGE_RECIPIENT="${AGE_RECIPIENT}" \
BACKUP_DIR="${BACKUP_ROOT}" \
PG_CONTAINER="${SRC_CONTAINER}" \
DB_NAME=ca_firm_drill \
DB_USERNAME=ca_firm_drill \
VAULT_VOLUME_DIR="${VAULT_SRC}" \
  bash "${SCRIPT_DIR}/backup.sh"

BUNDLE_FILE="$(find "${BACKUP_ROOT}/daily" -maxdepth 1 -type f -name 'ca-firm-backup-*.tar.gz.age' | head -n 1)"
if [[ -z "${BUNDLE_FILE}" ]]; then
  echo "ERROR: Encrypted backup bundle was not created!" >&2
  exit 1
fi

echo "[5/7] Starting fresh target PostgreSQL container (${DST_CONTAINER})..."
docker run -d --name "${DST_CONTAINER}" \
  -p 127.0.0.1:0:5432 \
  -e POSTGRES_DB=ca_firm_drill \
  -e POSTGRES_USER=ca_firm_drill \
  -e POSTGRES_PASSWORD=drill-test-password \
  pgvector/pgvector:pg17 >/dev/null

DST_PORT="$(docker port "${DST_CONTAINER}" 5432/tcp | head -n 1 | awk -F: '{print $NF}')"
for _ in $(seq 1 30); do
  if docker exec "${DST_CONTAINER}" pg_isready -U ca_firm_drill -d ca_firm_drill >/dev/null 2>&1; then
    break
  fi
  sleep 1
done

echo "[6/7] Running deploy/restore.sh against fresh target database & empty vault dir..."
BACKUP_AGE_IDENTITY="${AGE_KEY_FILE}" \
PG_CONTAINER="${DST_CONTAINER}" \
DB_NAME=ca_firm_drill \
DB_USERNAME=ca_firm_drill \
VAULT_RESTORE_DIR="${VAULT_DST}" \
  bash "${SCRIPT_DIR}/restore.sh" "${BUNDLE_FILE}"

echo "[7/7] Verifying row counts across all core/audit/recovery tables & decrypting vault blob..."
for tbl_pair in "users:${SRC_USERS}" "mfa_recovery_codes:${SRC_RECOVERY}" "audit_events:${SRC_AUDIT}" "clients:${SRC_CLIENTS}" "tasks:${SRC_TASKS}" "vault_documents:${SRC_VAULT}"; do
  tbl="${tbl_pair%%:*}"
  expected="${tbl_pair##*:}"
  actual="$(query_count "${DST_CONTAINER}" "${tbl}")"
  if [[ "${actual}" != "${expected}" ]]; then
    echo "ERROR: Row count mismatch for '${tbl}': expected=${expected}, actual=${actual}" >&2
    exit 1
  fi
  echo "  OK table '${tbl}': ${actual} rows match"
done

java -jar "${JAR_FILE}" \
  --spring.main.web-application-type=none \
  --app.bootstrap.enabled=false \
  --app.rotate-keys=false \
  --app.verify-restore-drill=true \
  --app.restore-drill.expected-vault-sha256="${EXPECTED_VAULT_SHA256}" \
  --spring.datasource.url="jdbc:postgresql://127.0.0.1:${DST_PORT}/ca_firm_drill" \
  --spring.datasource.username=ca_firm_drill \
  --spring.datasource.password=drill-test-password \
  --app.security.allow-default-dev-key=false \
  --app.security.active-key-version=v1 \
  --app.security.pii-encryption-key="${TEST_AES_KEY_B64}" \
  --app.security.pii-key-ring="v1:${TEST_AES_KEY_B64}" \
  --app.security.hmac-pepper="${TEST_HMAC_PEPPER}" \
  --app.vault.storage-dir="${VAULT_DST}"

echo "Restore drill PASSED: checksum verified, row counts match, and vault document decrypted to original bytes."
