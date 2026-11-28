#!/usr/bin/env bash
# Finsure PostgreSQL backup (custom format, compressed). Schedule with cron, e.g.:
#   15 1 * * * /opt/finsure/bin/backup.sh >> /opt/finsure/logs/backup.log 2>&1
# Credentials: use ~/.pgpass of the executing user (chmod 600), never inline passwords.
set -euo pipefail

DB_NAME="${FINSURE_BACKUP_DB:-finsure}"
DB_USER="${FINSURE_BACKUP_USER:-finsure}"
DB_HOST="${FINSURE_BACKUP_HOST:-localhost}"
BACKUP_DIR="${FINSURE_BACKUP_DIR:-/var/backups/finsure}"
RETENTION_DAYS="${FINSURE_BACKUP_RETENTION_DAYS:-30}"

mkdir -p "$BACKUP_DIR"
STAMP="$(date +%Y%m%d-%H%M%S)"
FILE="$BACKUP_DIR/${DB_NAME}-${STAMP}.dump"

pg_dump --host="$DB_HOST" --username="$DB_USER" --format=custom --compress=9 --no-owner --file="$FILE" "$DB_NAME"
pg_restore --list "$FILE" > /dev/null   # verify the archive is readable
sha256sum "$FILE" > "$FILE.sha256"

find "$BACKUP_DIR" -name "${DB_NAME}-*.dump*" -mtime +"$RETENTION_DAYS" -delete
echo "$(date -Is) backup ok: $FILE"
# Copy $FILE off-server (rsync/S3-compatible storage) to protect against host loss.
