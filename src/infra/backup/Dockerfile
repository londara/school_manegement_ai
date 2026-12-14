# req: NFR-OPS-BACKUP, TM-011, ADR-002 (backups to a second Cambodian site, encrypted)
# Daily logical backup of the school database: pg_dump (custom format) encrypted with age to the backup site's
# object store. The private age key never enters the cluster, so a stolen backup or a compromised pod cannot be read.
# Same major version as the server (PostgreSQL 18), so pg_dump accepts it.
FROM postgres:18-trixie@sha256:64c8b0d31e4ab6ea665e8426ea406a94bf52de3c05b3a4a8bf713704eefa9328
RUN apt-get update \
 && apt-get install -y --no-install-recommends age curl ca-certificates \
 && rm -rf /var/lib/apt/lists/*
COPY --chmod=0755 backup.sh restore.sh /usr/local/bin/
USER postgres
ENTRYPOINT ["/usr/local/bin/backup.sh"]
