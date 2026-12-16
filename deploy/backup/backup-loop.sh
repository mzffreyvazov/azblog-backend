#!/usr/bin/env bash
set -euo pipefail

BACKUP_INTERVAL_SECONDS="${BACKUP_INTERVAL_SECONDS:-86400}"
BACKUP_ON_START="${BACKUP_ON_START:-true}"

STOP_REQUESTED=0
handle_signal() {
    STOP_REQUESTED=1
}
trap handle_signal TERM INT

PGHOST="${PGHOST:-postgres}"
PGPORT="${PGPORT:-5432}"
PGUSER="${PGUSER:-${POSTGRES_USER:-azblog}}"
PGDATABASE="${PGDATABASE:-${POSTGRES_DB:-azblog}}"

until pg_isready -h "${PGHOST}" -p "${PGPORT}" -U "${PGUSER}" -d "${PGDATABASE}" >/dev/null 2>&1; do
    if [[ "${STOP_REQUESTED}" == "1" ]]; then
        exit 0
    fi
    sleep 2
done

if [[ "${BACKUP_ON_START}" == "true" ]]; then
    /bin/bash /scripts/backup-postgres.sh
fi

while [[ "${STOP_REQUESTED}" == "0" ]]; do
    sleep "${BACKUP_INTERVAL_SECONDS}" &
    wait $! || true
    if [[ "${STOP_REQUESTED}" == "1" ]]; then
        break
    fi
    /bin/bash /scripts/backup-postgres.sh
done
