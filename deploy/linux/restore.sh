#!/usr/bin/env bash
# Restore a Finsure backup into a database. Stop the application first:
#   sudo systemctl stop finsure
#   ./restore.sh /var/backups/finsure/finsure-20261128-011500.dump finsure
#   sudo systemctl start finsure
set -euo pipefail

FILE="${1:?usage: restore.sh <dump-file> [database]}"
DB_NAME="${2:-finsure}"
DB_USER="${FINSURE_BACKUP_USER:-finsure}"
DB_HOST="${FINSURE_BACKUP_HOST:-localhost}"

if [[ -f "$FILE.sha256" ]]; then sha256sum --check "$FILE.sha256"; fi

read -r -p "This REPLACES all data in database '$DB_NAME'. Type the database name to continue: " CONFIRM
[[ "$CONFIRM" == "$DB_NAME" ]] || { echo "Aborted"; exit 1; }

pg_restore --host="$DB_HOST" --username="$DB_USER" --dbname="$DB_NAME" \
  --clean --if-exists --no-owner --single-transaction "$FILE"
echo "Restore completed into $DB_NAME. Start the application; Flyway will validate the schema."
