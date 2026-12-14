# Monitoring — School Management System

> **Status**: **DRAFT, pending G3**
> **Audience**: whoever runs the pilot system
> **Date**: 2026-12-14
> **Source**: dashboard `src/infra/grafana/dashboards/backend-overview.json` (provisioned from `src/infra/grafana/provisioning/`). The stack is Prometheus, Grafana, Loki and Alertmanager (ADR-002)

## 1. Dashboard "School SMS - Backend overview" (exists)

| Panel | What it shows | Healthy |
|---|---|---|
| Requests per second (by status) | Traffic by HTTP status | Mostly 2xx; 4xx follows normal use |
| Error rate (5xx share) | Server errors as a share of requests | Under 0.1 % (NFR-SCALE-01) |
| p95 latency by endpoint | Slowest 5 % per endpoint | Reads ≤ 200 ms, writes ≤ 300 ms |
| JVM heap used | Memory per pod | Under 75 % of the limit most of the time |
| DB connection pool (active / pending) | Hikari pool per pod (size 20) | Pending is 0 |

## 2. Application metrics (exist)

Scraped from the management port 8081 (`/actuator/prometheus`) of api and worker pods. The names below are the Micrometer names. In Prometheus, dots become underscores and counters gain `_total` (for example `sms_audit_chain_broken_total`).

| Metric | Meaning |
|---|---|
| `http_server_requests_seconds_*` | Request counts and latency by endpoint and status |
| `jvm_*`, `hikaricp_*` | Memory, threads, DB pool |
| `sms.audit.chain.checked` | Days of audit log checked by the nightly job |
| `sms.audit.chain.broken` | Days whose hash chain is broken. **Any value above 0 is an incident** |
| `sms.audit.anchor.mismatch` | Days whose audit rows no longer match the daily anchor kept in object storage (`audit-anchors/<day>.json`): rows deleted, or a chain recomputed. **Any value above 0 is an incident** (SEC-06) |
| `sms.jobs.finished{type,outcome}` | Job attempts finished, by job type and outcome (`succeeded`, `failed`, `retry`) |
| `sms.report.refresh.runs{status}` | Nightly report refresh runs by status (`SUCCEEDED`, `PARTIAL`, `FAILED`) |
| `sms.telegram.messages` | Telegram messages sent |
| `sms.telegram.link.paused{bot}` | Times a bot was paused because Telegram refused it |

Every metric carries `app=school-management` and `process=api` or `worker`. `http.server.requests` also has histogram buckets from 50 ms to 5 s, so p95 can be computed in Prometheus. The `sms.*` counters start at 0, so the first event is seen by `increase()`.

## 3. Alerts (rules in the repo)

The rules are in `src/infra/helm/school-sms/files/alerts.yaml`, with unit tests in `files/alerts.test.yaml`. CI checks them with `promtool check rules` and `promtool test rules`. With the Prometheus Operator, set `monitoring.prometheusRule.enabled: true` and the chart installs them as a `PrometheusRule`. Otherwise load the file into Prometheus.

**Still to do in the data center:** route the alerts in Alertmanager to the Telegram ops group and to email. The disk, restart and backup rules need kube-state-metrics and kubelet metrics; the certificate rule needs cert-manager metrics.

| Alert | Condition | Severity |
|---|---|---|
| `SmsServerErrors` | 5xx share > 1 % for 5 min | Critical |
| `SmsSlowRequests` | p95 > 500 ms for 10 min in school hours (07:00–17:00 Cambodian time) | Warning |
| `SmsPodsRestarting` | > 3 restarts in 15 min | Warning |
| `SmsWorkerNotReporting` | No worker metrics for 15 min | Critical |
| `SmsNightlyReportRefreshMissing`, `SmsNightlyRetentionMissing`, `SmsNightlyAuditCheckMissing` | No succeeded `REPORT_REFRESH`, `RETENTION` or `AUDIT_CHAIN_CHECK` job in 26 h | Warning |
| `SmsJobsFailing` | > 5 failed jobs of one type in 1 h | Warning |
| `SmsReportRefreshFailed` / `SmsReportRefreshPartial` | A refresh run ended `FAILED` / `PARTIAL` | Critical / Warning |
| `SmsAuditChainBroken` | `sms.audit.chain.broken` increases | Critical |
| `SmsAuditAnchorMismatch` | `sms.audit.anchor.mismatch` increases | Critical |
| `SmsTelegramLinkPaused` | `sms.telegram.link.paused` increases | Warning |
| `SmsVolumeAlmostFull` | A volume of the release > 80 % full | Warning |
| `SmsBackupTooOld` | No successful `db-backup` CronJob run in 26 h | Critical |
| `SmsCertificateExpiring` | TLS certificate expires in < 14 days | Warning |

There is no WAL-lag alert: continuous WAL archiving is not built yet (RUNBOOK §6 item 2).

## 4. Logs

Structured logs go to Loki. Each line carries a request ID and never personal data (ADR-005). Audit events are stored in the database table `audit_logs`, hash-chained and checked every night. They are not taken from the logs.
