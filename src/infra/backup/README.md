# Database backups

> req: NFR-OPS-BACKUP, TM-011, ADR-002. Written for the operators who run the pilot.

A daily encrypted logical backup of the school database is stored at the second Cambodian site. Every CI run also performs a real restore drill: it backs up the test database, restores it and compares every table (`.github/workflows/ci.yml`, step "Backup and restore drill").

| What | How |
|---|---|
| When | Every day at 02:30 Cambodian time, after the nightly jobs (Helm `backup.schedule`) |
| What is stored | `pg_dump` custom format of the whole `sms` database, encrypted with [age](https://age-encryption.org) for the backup key, plus its SHA-256 |
| Where | The backup site's object store, `backup.target` (for example `s3://sms-backups/db/`) |
| Who can read it | Only someone holding the **private** backup key. The cluster has only the public key |
| Alert | `SmsBackupTooOld` (critical): no successful backup in 26 hours |

## Limits for the pilot

- **RPO is 24 hours, not 5 minutes.** ADR-002 asks for continuous WAL archiving (pgBackRest) so that at most 5 minutes are lost. That runs on the database server itself and is set up together with the data-center PostgreSQL. Until then this daily dump is the backup. For 1–3 pilot schools, a day of attendance can be re-entered from the paper registers that run alongside the system during the first two weeks (CUTOVER-ROLLBACK §2).
- The dump is logical: a restore rebuilds indexes, which takes longer on a large database. Time it in the drill against the 4-hour RTO.

## One-time setup

1. **Backup key.** On an operator's computer (not in the cluster):
   ```sh
   age-keygen -o sms-backup.key      # prints "Public key: age1..."
   ```
   Store `sms-backup.key` offline in two places (for example, encrypted USB in the office safe and in the password manager of a second operator). Without it, no backup can be restored.
2. **Bucket at the backup site.** Create `sms-backups` with write-only credentials for the cluster (no read, no delete) and, if the store supports it, object lock or versioning, so a compromised cluster cannot delete old backups.
3. **Secret keys** in the existing Kubernetes Secret (`secrets.existingSecret`): `BACKUP_AGE_RECIPIENT` (the `age1...` public key), `BACKUP_S3_ACCESS_KEY`, `BACKUP_S3_SECRET_KEY`. `DB_OWNER_PASSWORD` is already there.
4. **Helm values:** `backup.enabled: true`, `backup.target`, `backup.s3Endpoint`, `backup.s3Region`. The image `school-sms-backup` is built by the deploy workflow with the same tag as the application.
5. **Alerts:** `monitoring.prometheusRule.enabled: true` (Prometheus Operator), or load `src/infra/helm/school-sms/files/alerts.yaml` into Prometheus.

## Restore (also the quarterly drill)

Run on a machine that can reach the database and holds the private key, using the same image:

```sh
# 1. a new, empty database (never restore over the live one)
createdb -h <db-host> -U postgres -O sms_owner sms_restore
# 2. fetch <name>.dump.age and <name>.dump.age.sha256 from the backup site into ./backups
# 3. restore (the SHA-256 is checked first)
docker run --rm --network host \
  -e PGHOST=<db-host> -e PGUSER=postgres -e PGDATABASE=sms_restore -e PGPASSWORD \
  -e AGE_IDENTITY_FILE=/keys/sms-backup.key \
  -v "$PWD/backups:/backups" -v "$PWD/keys:/keys:ro" \
  --entrypoint restore.sh <registry>/school-sms-backup:<tag> /backups/<name>.dump.age
```

Then compare row counts of the main tables with the source (the CI drill does it for every table). Record the date, the backup used, the time taken and who did it in the prod-gate checklist (item 8). To switch the application to a restored database, follow `deliverables/06-ops/CUTOVER-ROLLBACK.md` §3, row "Data damaged".
