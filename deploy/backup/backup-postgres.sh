#!/usr/bin/env bash
set -euo pipefail

PGHOST="${PGHOST:-postgres}"
PGPORT="${PGPORT:-5432}"
PGUSER="${PGUSER:-${POSTGRES_USER:-azblog}}"
PGPASSWORD="${PGPASSWORD:-${POSTGRES_PASSWORD:-}}"
PGDATABASE="${PGDATABASE:-${POSTGRES_DB:-azblog}}"
BACKUP_DIR="${BACKUP_DIR:-/backups}"
BACKUP_KEEP_DAYS="${BACKUP_KEEP_DAYS:-14}"
BACKUP_KEEP_WEEKS="${BACKUP_KEEP_WEEKS:-8}"

export PGHOST PGPORT PGUSER PGPASSWORD PGDATABASE

if [[ -z "${PGPASSWORD}" ]]; then
    echo "ERROR: PGPASSWORD / POSTGRES_PASSWORD must be set." >&2
    exit 1
fi

DAILY_DIR="${BACKUP_DIR}/daily"
WEEKLY_DIR="${BACKUP_DIR}/weekly"
mkdir -p "${DAILY_DIR}" "${WEEKLY_DIR}"

TIMESTAMP="$(date -u +%Y%m%dT%H%M%SZ)"
YEAR_WEEK="$(date -u +%G-W%V)"
DAY_OF_WEEK="$(date -u +%u)"

FINAL_FILE="${DAILY_DIR}/azblog_${TIMESTAMP}.dump"
TMP_FILE="${FINAL_FILE}.tmp"

cleanup() {
    rm -f "${TMP_FILE}"
}
trap cleanup EXIT

echo "[$(date -u +%Y-%m-%dT%H:%M:%SZ)] Starting PostgreSQL backup of database '${PGDATABASE}' on '${PGHOST}:${PGPORT}'..."
pg_dump \
    --format=custom \
    --compress=6 \
    --no-owner \
    --no-privileges \
    --file="${TMP_FILE}" \
    "${PGDATABASE}"

pg_restore --list "${TMP_FILE}" >/dev/null

mv "${TMP_FILE}" "${FINAL_FILE}"
sha256sum "${FINAL_FILE}" > "${FINAL_FILE}.sha256"
echo "[$(date -u +%Y-%m-%dT%H:%M:%SZ)] Daily backup verified: ${FINAL_FILE}"

WEEKLY_FILE="${WEEKLY_DIR}/azblog_${YEAR_WEEK}.dump"
if [[ "${DAY_OF_WEEK}" == "7" || ! -f "${WEEKLY_FILE}" ]]; then
    cp -f "${FINAL_FILE}" "${WEEKLY_FILE}"
    sha256sum "${WEEKLY_FILE}" > "${WEEKLY_FILE}.sha256"
    echo "[$(date -u +%Y-%m-%dT%H:%M:%SZ)] Weekly backup archived: ${WEEKLY_FILE}"
fi

find "${DAILY_DIR}" -maxdepth 1 -type f \( -name 'azblog_*.dump' -o -name 'azblog_*.dump.sha256' \) -mtime +"${BACKUP_KEEP_DAYS}" -delete
WEEKLY_DAYS=$((BACKUP_KEEP_WEEKS * 7))
find "${WEEKLY_DIR}" -maxdepth 1 -type f \( -name 'azblog_*.dump' -o -name 'azblog_*.dump.sha256' \) -mtime +"${WEEKLY_DAYS}" -delete
