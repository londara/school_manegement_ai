# Runbook — School Management System (SMS)

> **Status**: **DRAFT, pending G3**. It becomes version 1.0 when G3 is approved.
> **Audience**: whoever runs the pilot system (the PM now; an ops person later)
> **Date**: 2026-12-14 · **Approver**: PM
> **Related**: [cutover and rollback](CUTOVER-ROLLBACK.md) · [monitoring](MONITORING.md) · [key rotation](../../security/runbook-key-rotation.md) · [prod-gate checklist](../../security/prod-gate-checklist.md) · [ADR-002 hosting](../../docs/design/adr/ADR-002-hosting.md)

> ⚠️ **Not built yet**: the data-center cluster, database backups (pgBackRest) and alert rules (Alertmanager). The chart, images and dashboards exist; those three do not. §6 lists what must exist before the first pilot school goes live.

---

## 1. System overview

| Item | Value |
|---|---|
| System | School Management System: attendance, scores, ranking, report books, parents, Telegram, transfers, reports |
| Users (pilot) | 1–3 schools: directors, teachers, parents; district and national officers read reports |
| Owner | PM (sole approver); contact details in the private ops notes, not in the repo |
| Service hours | Users work 06:00–18:00 Cambodia time (UTC+7); the target is 99.5 % availability in those hours |
| Maintenance window | **Saturday 22:00 – Sunday 04:00 only**, never in a report-book week (NFR-OPS-MAINT) |
| Recovery targets | RPO 5 minutes, RTO 4 hours (pilot) |
| Hosting | Data center in Phnom Penh, Kubernetes (k3s or RKE2) on 3 servers (ADR-002) |

## 2. What runs where

```mermaid
flowchart LR
  U[Phones and PCs] -->|HTTPS| IN[NGINX ingress + TLS]
  TG[Telegram] -->|webhook| IN
  IN --> WEB[web: Next.js, 2–10 pods]
  IN --> API[api: Spring Boot, 2–20 pods]
  WEB --> API
  API --> PGB[PgBouncer :6432] --> PG[(PostgreSQL 18 + replica)]
  API --> R[(Redis)]
  API --> S3[(SeaweedFS S3 :8333)]
  API --> AV[ClamAV :3310]
  WK[worker: jobs + Chromium PDF, 1 pod] --> PGB
  WK --> R
  WK --> S3
  WK -->|HTTPS| TGAPI[Telegram API]
  MIG[migrate Job: Flyway, per release] --> PG
```

| Part | Kubernetes object (Helm chart `src/infra/helm/school-sms`) | Notes |
|---|---|---|
| web | Deployment `school-sms-web`, HPA 2–10, PDB min 1 | Next.js on port 3000 |
| api | Deployment `school-sms-api`, HPA 2–20, PDB min 1 | Port 8080. Management port 8081 (health, metrics), never exposed by the ingress |
| worker | Deployment `school-sms-worker`, 1 replica | Runs background jobs and Chromium for PDFs. Has no JWT signing key (SEC-03). Its outbound traffic is limited by NetworkPolicy |
| migrate | Job, runs before each release | The only pod with the DB owner password. App pods run with Flyway off |
| Data stores | PostgreSQL, PgBouncer, Redis, SeaweedFS, ClamAV | Run by the operators named in ADR-002, outside this chart |
| Secrets | Kubernetes Secret `school-sms-secrets` | Key names are listed in the prod-gate checklist, item 2. Values come from the secret store, never from git |

## 3. Daily routine

### 3.1 Every morning before 06:30

- [ ] Grafana "School SMS - Backend overview": 5xx share under 0.1 %, p95 under 200 ms for reads and 300 ms for writes, DB pool shows nothing pending.
- [ ] The nightly jobs finished (§3.2). Run on the primary database as an admin:

```sql
-- the night's system jobs: all should be SUCCEEDED, finished before 06:00
select job_type, status, started_at, finished_at, error_code
from jobs
where requested_by is null and created_at > now() - interval '12 hours'
order by created_at;

-- anything failed or stuck in the last day
select id, job_type, status, attempts, error_code, error_detail, heartbeat_at
from jobs
where (status = 'FAILED' and finished_at > now() - interval '1 day')
   or (status = 'RUNNING' and heartbeat_at < now() - interval '10 minutes');
```

- [ ] The metric `sms.audit.chain.broken` is 0. If not, see §5.5.

### 3.2 Nightly jobs (automatic)

The setting `refresh-at: "01:00"` queues one job of each type a night, across all processes:

| Job | What it does | Must finish |
|---|---|---|
| `REPORT_REFRESH` | Rebuilds the report summaries that directors and officers read ("data as of") | Before 06:00. A run with unreadable values ends FAILED (MN-08) |
| `RETENTION` | Deletes data past its retention period | Before 06:00 |
| `AUDIT_CHAIN_CHECK` | Checks the previous day's audit-log hash chain | Before 06:00 |

### 3.3 Weekly

- [ ] Monday: read the Security workflow (runs every Monday 02:00) and the Trivy and CodeQL results. Plan fixes for HIGH and CRITICAL findings.
- [ ] Friday: read the week's load and error trends, and check that a backup file arrived at the backup site for every night of the week (`kubectl -n <ns> get cronjob,jobs | grep db-backup` shows the last runs).

### 3.4 Quarterly and yearly

- Restore drill from backup into a new database, then time it against the 4-hour RTO (NFR-OPS-BACKUP). Steps: [backup README](../../src/infra/backup/README.md#restore-also-the-quarterly-drill).
- JWT key rotation every 90 days; the column encryption key yearly ([key-rotation runbook](../../security/runbook-key-rotation.md)).

## 4. Common tasks

| Task | How |
|---|---|
| Deploy a release | Merge to `main`. CI runs, then the Deploy workflow builds, scans, pushes and runs `helm upgrade --rollback-on-failure --wait`. Full steps: [CUTOVER-ROLLBACK.md](CUTOVER-ROLLBACK.md) |
| See a pod's health | `kubectl -n <ns> port-forward deploy/school-sms-api 8081` then `curl localhost:8081/actuator/health/readiness` |
| Read logs | `kubectl -n <ns> logs deploy/school-sms-api --since=30m`. Logs carry a request ID and no personal data. Search by the `requestId` a user sees in an error message |
| Retry a failed job | Jobs retry by themselves up to `max_attempts` (3). After that, the user starts it again from the screen. Don't edit `jobs` rows by hand |
| Unlock a user | A school admin or a higher role does this in the app (Users → Unlock). The rules allow only a higher rank inside the caller's scope (N-02) |
| Register the Telegram webhook | After a new bot token or webhook secret: call Telegram's `setWebhook` with the bot's webhook URL and `secret_token`. The app does not do this by itself |
| Switch on API docs (temporarily) | Set `springdoc.api-docs.enabled=true` on one api pod in a non-production namespace. Never in production (ADR-004) |

## 5. Troubleshooting

### 5.1 Pods restart or are not ready
1. `kubectl -n <ns> get pods` and `kubectl describe pod <pod>`: look at the events.
2. Look for `OOMKilled`. The JVM exits on OutOfMemoryError on purpose; raise the memory limit in values.
3. Readiness fails when PostgreSQL or Redis can't be reached. Check PgBouncer (`:6432`) and Redis (`:6379`) first.

### 5.2 Users see "busy" when they upload a file
ClamAV isn't answering. Uploads are refused rather than accepted unscanned. Check the `clamav` pod and port 3310.

### 5.3 Slow screens (p95 over the limit)
1. In Grafana, find the slow endpoint and look at the DB pool panel. Pending connections mean PostgreSQL is the bottleneck.
2. In PostgreSQL, check `pg_stat_activity` for long queries and locks.
3. Before report-book days, check that the nightly `REPORT_REFRESH` succeeded. Otherwise every director's dashboard is slow and out of date.

### 5.4 Parents get no Telegram messages
1. Check the metric `sms.telegram.link.paused{bot}`: a value above 0 means Telegram refused the bot (wrong token or blocked).
2. Check that the webhook is registered (§4) and that the worker can reach `api.telegram.org` on 443.
3. Check for failed `ABSENCE_ALERT`, `RESULTS_READY` or `ANNOUNCEMENT_TELEGRAM` jobs (§3.1).

### 5.5 The audit chain is broken (`sms.audit.chain.broken` > 0)
Treat it as a security incident. Someone may have changed audit rows.
1. Don't change anything. Record the job ID and the day it reports.
2. Tell the PM. Follow the incident template (`templates/` incident postmortem).
3. Compare against the backup from before that day to find the changed rows. The daily anchors in object storage (`audit-anchors/<day>.json`) give each chain's row count and last hash for each day.

### 5.7 Audit rows don't match the anchor (`sms.audit.anchor.mismatch` > 0)
The nightly check compares the last 7 days with the anchors written outside the database. A mismatch means audit rows of that day were deleted, or a chain was recomputed after the fact. Handle it like §5.5. The job's summary names the day and the chains that differ.

### 5.6 Report books or PDFs fail
The `REPORT_BOOK_PDF` job uses Chromium in the worker. Check the worker's `/tmp` space (512 Mi), its memory, and its logs. Khmer text needs the Khmer OS fonts that are in the worker image (ADR-009).

## 6. Before the first pilot school goes live

| # | Item | State |
|---|---|---|
| 1 | Data-center cluster and `DEV_KUBECONFIG` / production kubeconfig in GitHub environments | Not ready. Deploy currently skips the helm step |
| 2 | Backups to a second Cambodian site, and one restore drill | **Daily encrypted backup built** (Helm `backup.enabled`, [backup README](../../src/infra/backup/README.md)); every CI run restores a backup and compares all tables. Still to do: the backup key and bucket, and one drill on the real cluster. pgBackRest with continuous WAL (RPO 5 min) is set up with the data-center PostgreSQL; until then RPO is 24 h |
| 3 | Alert rules: 5xx share, p95, pod restarts, failed nightly jobs, `sms.audit.chain.broken`, disk space, backup age. Send to the Telegram ops group and email | **Rules built and tested in CI** ([MONITORING §3](MONITORING.md)). Still to do: Alertmanager routing to Telegram and email |
| 4 | All 14 items of the [prod-gate checklist](../../security/prod-gate-checklist.md) ticked and signed | Open |
| 5 | Full-size load runs (PM decision P-1) | Open |
