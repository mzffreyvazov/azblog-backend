# Production Deployment Guide (`azblog-backend`)

## 1. Prerequisites
- Linux VPS with Docker Engine + Docker Compose v2 (`docker compose`)
- DNS `A` (and optional `AAAA`) records for your domain pointing to the VPS IP
- Ports `80/tcp`, `443/tcp`, and `443/udp` open in your firewall (`ufw allow 80,443/tcp && ufw allow 443/udp`)

## 2. Configure Environment
```bash
cp .env.prod.example .env
# Edit .env with strong POSTGRES_PASSWORD, ADMIN_PASSWORD (>=12 chars or BCrypt hash),
# AZBLOG_DOMAIN, ACME_EMAIL, and AZBLOG_PUBLIC_BASE_URL.
```

Ensure the local media directory is writable by the non-root container user (`UID/GID 1001`):
```bash
mkdir -p ./data/media ./backups/postgres
chown -R 1001:1001 ./data/media
```

## 3. Migrate Existing Local Media & Database (Optional)
Copy your local `./data/media` directory to the server's `./data/media` (preserving `chown -R 1001:1001 ./data/media`).

To export from your local dev PostgreSQL container and restore onto the server:
```bash
# On dev machine:
docker exec -t azblog-postgres pg_dump -U azblog -d azblog --format=custom --no-owner --no-privileges > azblog-seed.dump

# On server (after starting postgres):
docker compose -f docker-compose.prod.yml up -d postgres
docker compose -f docker-compose.prod.yml exec -T pg-backup /bin/bash /scripts/restore-postgres.sh /backups/azblog-seed.dump --yes
```

## 4. Build & Launch Production Stack
```bash
docker compose -f docker-compose.prod.yml up -d --build
docker compose -f docker-compose.prod.yml ps
```

Caddy automatically obtains and renews Let's Encrypt TLS certificates for `$AZBLOG_DOMAIN` and proxies traffic to `app:8888`. `/actuator/**` is blocked at the Caddy edge (`404`).

## 5. Automated & Manual PostgreSQL Backups
- `pg-backup` runs `deploy/backup/backup-postgres.sh` on startup (`BACKUP_ON_START=true`) and every `BACKUP_INTERVAL_SECONDS` (default `86400s` = 24h), storing verified custom-format dumps + `.sha256` checksums under `./backups/postgres/daily/` and `./backups/postgres/weekly/`.
- Trigger an on-demand backup:
  ```bash
  docker compose -f docker-compose.prod.yml exec pg-backup /bin/bash /scripts/backup-postgres.sh
  ```
- Restore a backup:
  ```bash
  docker compose -f docker-compose.prod.yml exec pg-backup /bin/bash /scripts/restore-postgres.sh /backups/daily/<dump-file>.dump
  ```
