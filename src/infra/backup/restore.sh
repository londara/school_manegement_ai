#!/bin/bash
# req: NFR-OPS-BACKUP (RTO 4 h), TM-011 — restore drill and real restore
# Usage: restore.sh <backup file (.dump.age)>
#   Checks the SHA-256 next to the file, decrypts it with the private backup key and restores it into PGDATABASE,
#   which must exist and be empty (create it first: createdb -O sms_owner <name>).
#   AGE_IDENTITY_FILE  the private backup key (only on the operator's machine or the restore pod, never stored in
#                      the cluster), PG* as for backup.sh. Run as a superuser or the owner of the new database.
set -euo pipefail

file="${1:?usage: restore.sh <backup.dump.age>}"
: "${PGDATABASE:?}" "${AGE_IDENTITY_FILE:?}"
if [ -f "$file.sha256" ]; then
  (cd "$(dirname "$file")" && sha256sum --check --status "$(basename "$file").sha256") \
    || { echo "restore FAILED: $file does not match its SHA-256" >&2; exit 1; }
fi
work=$(mktemp -d "${TMPDIR:-/tmp}/restore.XXXXXX")
trap 'rm -rf "$work"' EXIT
# decrypted to a file: pg_restore needs a seekable archive to restore objects in dependency order
age --decrypt --identity "$AGE_IDENTITY_FILE" --output "$work/db.dump" "$file"
pg_restore --no-password --single-transaction --exit-on-error --dbname="$PGDATABASE" "$work/db.dump"
echo "restore ok: $file into $PGDATABASE"
