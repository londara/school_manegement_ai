#!/bin/bash
# req: NFR-OPS-BACKUP, TM-011, ADR-002
# Dumps the database, encrypts it for the backup key's public half, and stores it with its SHA-256.
#   PGHOST, PGPORT, PGUSER, PGPASSWORD, PGDATABASE  the database; the user must own the tables (sms_owner), because
#                                                   pg_dump refuses to write a dump that row-level security would cut
#   AGE_RECIPIENT    public key "age1..." of the backup key (the private key stays offline with the operators)
#   BACKUP_TARGET    a folder (/backups) or s3://bucket/prefix/ on the backup site
#   S3_ENDPOINT, S3_REGION, S3_ACCESS_KEY, S3_SECRET_KEY   for an s3:// target (path-style, SigV4)
# Nothing secret is written to the log or put on a command line.
set -euo pipefail

: "${PGDATABASE:?}" "${AGE_RECIPIENT:?}" "${BACKUP_TARGET:?}"
stamp=$(date -u +%Y%m%dT%H%M%SZ)
name="${PGDATABASE}-${stamp}.dump.age"
work=$(mktemp -d "${TMPDIR:-/tmp}/backup.XXXXXX")
trap 'rm -rf "$work"' EXIT

# to a file first: a custom-format dump written to a pipe has no data offsets, and pg_restore can then fail
pg_dump --format=custom --compress=6 --no-password --file="$work/db.dump"
age --encrypt --recipient "$AGE_RECIPIENT" --output "$work/$name" "$work/db.dump"
rm -f "$work/db.dump"
size=$(stat -c %s "$work/$name")
if [ "$size" -lt 1024 ]; then
  echo "backup FAILED: $name is only $size bytes" >&2
  exit 1
fi
(cd "$work" && sha256sum "$name" > "$name.sha256")

case "$BACKUP_TARGET" in
  s3://*)
    : "${S3_ENDPOINT:?}" "${S3_ACCESS_KEY:?}" "${S3_SECRET_KEY:?}"
    path="${BACKUP_TARGET#s3://}"
    for f in "$name" "$name.sha256"; do
      # the key pair goes to curl on stdin (-K -), never on its command line
      printf 'user = "%s:%s"\n' "$S3_ACCESS_KEY" "$S3_SECRET_KEY" | curl -fsS -K - \
        --aws-sigv4 "aws:amz:${S3_REGION:-us-east-1}:s3" --upload-file "$work/$f" "${S3_ENDPOINT%/}/${path%/}/$f"
    done
    ;;
  /*)
    cp "$work/$name" "$work/$name.sha256" "${BACKUP_TARGET%/}/"
    ;;
  *)
    echo "BACKUP_TARGET must be a folder or s3://bucket/prefix/" >&2
    exit 2
    ;;
esac
echo "backup ok: $name, $size bytes, sha256 $(cut -d' ' -f1 < "$work/$name.sha256")"
