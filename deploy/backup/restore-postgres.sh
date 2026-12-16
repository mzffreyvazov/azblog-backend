#!/usr/bin/env bash
set -euo pipefail

if [[ $# -lt 1 ]]; then
    echo "Usage: $0 <path-to-dump> [--yes]" >&2
    exit 1
fi

DUMP_FILE="$1"
AUTO_CONFIRM="${2:-}"

if [[ ! -f "${DUMP_FILE}" ]]; then
    echo "ERROR: Dump file not found: ${DUMP_FILE}" >&2
    exit 1
fi

PGHOST="${PGHOST:-postgres}"
PGPORT="${PGPORT:-5432}"
PGUSER="${PGUSER:-${POSTGRES_USER:-azblog}}"
PGPASSWORD="${PGPASSWORD:-${POSTGRES_PASSWORD:-}}"
PGDATABASE="${PGDATABASE:-${POSTGRES_DB:-azblog}}"

export PGHOST PGPORT PGUSER PGPASSWORD PGDATABASE

if [[ -z "${PGPASSWORD}" ]]; then
    echo "ERROR: PGPASSWORD / POSTGRES_PASSWORD must be set." >&2
    exit 1
fi

if [[ -f "${DUMP_FILE}.sha256" ]]; then
    echo "Verifying SHA-256 checksum..."
    sha256sum -c "${DUMP_FILE}.sha256"
fi

echo "Verifying pg_restore archive contents..."
pg_restore --list "${DUMP_FILE}" >/dev/null

if [[ "${AUTO_CONFIRM}" != "--yes" ]]; then
    read -r -p "This will overwrite tables in '${PGDATABASE}' on '${PGHOST}:${PGPORT}'. Continue? [y/N] " REPLY
    if [[ ! "${REPLY}" =~ ^[Yy]$ ]]; then
        echo "Restore cancelled."
        exit 0
    fi
fi

pg_restore \
    --clean \
    --if-exists \
    --no-owner \
    --no-privileges \
    --dbname="${PGDATABASE}" \
    "${DUMP_FILE}"

echo "Restore completed successfully from ${DUMP_FILE}."
