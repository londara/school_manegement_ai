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
| `sms.telegram.messages` | Telegram messages sent |
| `sms.telegram.link.paused{bot}` | Times a bot was paused because Telegram refused it |

## 3. Alerts (to build before go-live)

None of these exist yet. They should go to the Telegram ops group and to email.

| Alert | Condition | Severity |
|---|---|---|
| Server errors | 5xx share > 1 % for 5 min | Critical |
| Slow | p95 > 500 ms for 10 min in school hours | Warning |
| Pods restarting | > 3 restarts in 15 min | Warning |
| Nightly jobs | No SUCCEEDED `REPORT_REFRESH`, `RETENTION` or `AUDIT_CHAIN_CHECK` by 06:00 | Warning |
| Audit chain | `sms.audit.chain.broken` > 0 | Critical |
| Telegram paused | `sms.telegram.link.paused` increases | Warning |
| Disk | PostgreSQL or SeaweedFS volume > 80 % | Warning |
| Backups | Last successful backup > 26 h old, or WAL archive lag > 5 min | Critical |
| Certificate | TLS certificate expires in < 14 days | Warning |

## 4. Logs

Structured logs go to Loki. Each line carries a request ID and never personal data (ADR-005). Audit events are stored in the database table `audit_logs`, hash-chained and checked every night. They are not taken from the logs.
