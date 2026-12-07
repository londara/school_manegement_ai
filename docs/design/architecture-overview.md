# Architecture Overview — School Management System

> **Version**: 1.0
> **Date**: 2026-12-03
> **Inputs**: [REQUIREMENTS-SPEC.md](../requirements/REQUIREMENTS-SPEC.md) (G1), [DATABASE_DESIGN.md](../plans/DATABASE_DESIGN.md), [API_REQUIREMENTS.md](../plans/API_REQUIREMENTS.md)
> **Decisions**: [ADR-001](adr/ADR-001-tech-stack.md) … [ADR-007](adr/ADR-007-jobs-idempotency.md)
> **Status**: **APPROVED (G2)**, 2026-12-03

---

## 1. Style

A **modular monolith**: one Spring Boot code base with clear domain modules, deployed as two process types — **api** (HTTP) and **worker** (jobs) — plus the **Next.js** web app. This keeps the pilot simple for a small team, while every process is stateless and scales horizontally for national load. Modules talk through Java interfaces and domain events, so a module can be split out later if needed.

## 2. System Context

```mermaid
flowchart LR
  subgraph Users
    T[Teacher<br/>phone]
    D[Director / admin]
    O[District / province officer]
    P[Parent]
    S[Student 10-12]
    A[Super admin]
  end
  TG[Telegram<br/>Bot API]
  SYS((School Management<br/>System<br/>Cambodian data center))
  T & D & O & S & A -->|HTTPS web| SYS
  P -->|HTTPS web| SYS
  P <-->|chat| TG
  TG <-->|webhook / Bot API| SYS
  AI[AI provider<br/>Phase 2 only]
  SYS -.->|minimum data| AI
```

## 3. Containers (deployment view)

```mermaid
flowchart TB
  user[Browser / phone] -->|HTTPS| cdn[CDN<br/>static files only, optional]
  user -->|HTTPS| ing
  cdn --> ing[Ingress NGINX<br/>TLS, rate limit, IP allow-list for Telegram]
  tg[Telegram] -->|webhook + secret| ing
  ing -->|/| web[Next.js web<br/>N pods]
  ing -->|/api/*| api[Spring Boot api<br/>N pods, virtual threads]
  web -->|server-side fetch| api
  api --> pgb[PgBouncer]
  pgb --> pgp[(PostgreSQL primary)]
  pgb --> pgr[(PostgreSQL replicas<br/>reports / reads)]
  pgp -. streaming replication .-> pgr
  api --> redis[(Redis<br/>cache, rate limits,<br/>idempotency, locks, streams)]
  api --> minio[(MinIO<br/>PDFs, imports)]
  worker[Spring Boot worker<br/>N pods] --> redis
  worker --> pgb
  worker --> minio
  worker -->|Bot API| tg
  pgp -->|pgBackRest WAL + daily full| bk[(Backup site<br/>2nd Cambodian location)]
  mon[Prometheus · Grafana · Loki · Alertmanager] -.-> api & worker & web & pgp & redis
  vault[Vault / secrets] -.-> api & worker
```

| Container | Tech | Scales by | Notes |
|---|---|---|---|
| Next.js web | Next.js + shadcn/ui + Tailwind | Pods (stateless) | Server Components; calls API server-side with the user's cookie; Khmer / English |
| api | Spring Boot 4, Java 25 | Pods (stateless) | REST `/api/v1`, Telegram webhook |
| worker | Same code, `worker` profile | Pods per queue | Ranking, PDF, import / export, Telegram, nightly jobs |
| PostgreSQL | Primary + replicas, PgBouncer | Replicas; later sharding by province | Partitioned large tables, RLS |
| Redis | Sentinel (pilot) → Cluster (national) | Shards | Not the source of truth |
| MinIO | Distributed | Nodes | Files expire after 30 days |

## 4. Backend Modules

```mermaid
flowchart LR
  subgraph api_worker [Spring Boot code base]
    auth[auth<br/>login, sessions, roles, scopes]
    org[org<br/>locations, schools, reference]
    people[people<br/>staff, students, guardians]
    acad[academic<br/>years, periods, curriculum, mentions]
    cls[classes<br/>classes, enrollments, assignments, promotion]
    att[attendance]
    asm[assessment<br/>scores, lock, results, report books]
    trf[transfer<br/>transfers, certificates, history]
    com[communication<br/>announcements, notifications, telegram]
    rpt[reporting<br/>dashboards, summaries, exports]
    aud[audit]
    job[jobs<br/>outbox, streams, scheduler]
    shared[shared<br/>errors, i18n, khmer digits, security, cache]
  end
  att --> cls
  asm --> cls & acad
  cls --> people & org
  trf --> cls & people
  com --> people
  rpt --> att & asm & cls
  att & asm & cls & people & trf & auth --> aud
  asm & att & com & rpt --> job
```

**Package layout** (`src/backend`): `…/<module>/{api, application, domain, infrastructure}` — controllers → application services (transactions, permission checks, audit) → domain → repositories. Each module owns its tables; other modules use its application interfaces, not its repositories.

## 5. Key Flows

### 5.1 Save attendance (UC-004)

```mermaid
sequenceDiagram
  participant T as Teacher (Next.js)
  participant A as api
  participant R as Redis
  participant DB as PostgreSQL
  participant W as worker
  participant TG as Telegram
  T->>A: PUT /classes/77/attendance?date=… (Idempotency-Key)
  A->>R: check idempotency key, rate limit
  A->>DB: BEGIN; SET LOCAL scope; check assignment + 3-day rule
  A->>DB: upsert day attendance + replace absences; audit if correction; outbox rows
  A->>DB: COMMIT
  A->>R: store idempotency response
  A-->>T: 200 (p95 ≤ 300 ms)
  W->>R: read stream (telegram, priority 1)
  W->>TG: send absence alert (≤ 30 msg/s per bot)
```

### 5.2 Publish results → parents read (UC-005, UC-006)

1. Director `POST /results/calculate` → 202 + job; worker takes the per-school lock, calculates averages (coefficients, ½ + ½ rule), ranks (1, 2, 2, 4), mentions; writes `student_results`.
2. Director `POST /results/publish` → sets `published_at`; outbox → worker **pre-fills Redis** with each student's report book (Khmer and English) and queues "results ready" messages.
3. Parent opens the report book → api reads Redis (p95 ≤ 50 ms); cache miss → replica → refill.

## 6. Cross-Cutting Concerns

| Concern | Approach | ADR / REQ |
|---|---|---|
| Authentication | JWT (15 min) + rotating refresh cookies, Argon2id | ADR-006 |
| Authorization | Permission → scope → RLS | ADR-004, NFR-SEC-ACCESS |
| Personal data | Classes S / P / E / O, column encryption for S | ADR-004 |
| Audit | Same-transaction, append-only, hash chain | ADR-005 |
| Idempotency / jobs | Idempotency-Key, outbox + Redis Streams | ADR-007 |
| Caching | Redis read-through, delete after commit | ADR-003 |
| Errors | RFC 9457 + error catalog (km / en, Khmer digits) | API Appendix A, NFR-USE-05 |
| i18n | next-intl (web), message bundles (API); `formatNumber(km)` → ០–៩ | NFR-USE-01/05 |
| Observability | Micrometer, OpenTelemetry, Loki, request ID everywhere | NFR-OPS-MON |
| Config | Environment variables + Vault; no secrets in Git | ADR-004 |

## 7. Repository Layout

```
harness-standards-main/
├── src/
│   ├── backend/      Spring Boot 4 (Maven), modules per §4
│   ├── frontend/     Next.js + shadcn/ui + Tailwind
│   └── infra/        Helm charts, Kubernetes manifests, Ansible; local Windows setup guide (no Docker)
├── docs/             planning, requirements, design, plans
└── .github/workflows CI/CD (GitHub Actions)
```

## 8. Environments

| Env | Where | Data |
|---|---|---|
| local | Developer PC: installed PostgreSQL 18 + Redis 8 (WSL), no Docker | Synthetic |
| dev | Data center, small cluster | Synthetic |
| staging | Data center, production-like (incl. load test at G3) | Synthetic at 10,000-school scale |
| prod | Data center (+ backup site) | Real |
