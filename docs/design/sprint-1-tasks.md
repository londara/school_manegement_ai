# Sprint 1 Task List — Foundation, Login, Schools

> **Sprint**: 1 (weeks 5–6)
> **Goal**: a user can log in and see their role menu end to end on the dev environment, with CI, security checks and the base for every later sprint.
> **Requirements**: FR-AUTH-001..005, 007..009 · FR-ADM-001, 002, 003, 008 · FR-OPS-003 · base for NFR-SEC-*, NFR-USE-01/04/05, NFR-OPS-MON
> **Status**: **AGREED** (PM, G2 2026-12-03)

---

## 1. Tasks

| ID | Task | Owner (agent) | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S1-T01 | Backend skeleton: Maven (`mvnw`), Spring Boot 4 (newest stable), Java 25, module packages (ADR §4), api / worker profiles, virtual threads; record versions in ADR-001 | backend-developer | — | CONST-TECH-01 | `./mvnw verify` green |
| S1-T02 | Frontend skeleton: Next.js (newest stable), TypeScript, Tailwind CSS, shadcn/ui init, theme (light / dark), Khmer font, next-intl km / en; record versions in ADR-001 | frontend-developer | — | CONST-TECH-02, NFR-USE-04 | App runs; lint + type check green |
| S1-T03 | Local setup without Docker: installed PostgreSQL 18 + Redis 8 (WSL), guide + init script | backend-developer | S1-T01 | CONST-TECH-03 | `docker compose up` + app connects |
| S1-T04 | CI (GitHub Actions): build, unit tests (H2), PostgreSQL tests against a CI PostgreSQL service, JaCoCo, Vitest, lint, CodeQL, Dependabot, gitleaks, Trivy, SBOM | qa-engineer | S1-T01, S1-T02 | TEST-PLAN §1, §5 | PR checks run and block on failure |
| S1-T05 | Flyway baseline: locations, levels, grades, tracks, schools, school_levels, users, roles, permissions, role_permissions, user_roles (with scope CHECK), user_sessions, verification_codes, login_history, audit_logs (partitioned, append-only grants) | data-model-designer → backend-developer | S1-T03 | FR-ADM-001/002/008, ADR-003, ADR-005 | Migrates empty PostgreSQL; seed data loaded |
| S1-T06 | H2 test schema (drift check removed: no Docker, PM 2026-12-03) | backend-developer | S1-T05 | CONST-TECH-04, ADR-003 | H2 tests pass |
| S1-T07 | Shared: RFC 9457 errors + error catalog (km / en, Khmer digits in km), request ID filter, structured logging with PII allow-list | backend-developer | S1-T01 | API App. A, NFR-USE-01/05, NFR-SEC-LOG | Catalog codes from A.2–A.4 return correct messages |
| S1-T08 | Auth: login, Argon2id, lockout (Redis + DB fallback), JWT ES256 + rotating refresh cookies, CSRF, logout / logout-all / sessions, first-login password change | backend-developer | S1-T05, S1-T07 | FR-AUTH-001..005, ADR-006 | TC-001-01..04, 07 pass |
| S1-T09 | Authorization: permissions, role scopes, `SET LOCAL` scope + RLS policies (users / schools), 404 outside scope | backend-developer + security-auditor | S1-T08 | NFR-SEC-ACCESS, ADR-004 | Role / scope tests incl. RLS on PostgreSQL |
| S1-T10 | Users & roles API: create users (temp password), assign / remove roles with scope rules, reset password, unlock, force logout; role-permission editing | backend-developer | S1-T09 | FR-ADM-002/003, FR-AUTH-007 | TC-002-02/03 pass |
| S1-T11 | Schools & reference API: locations (+ gazetteer import stub), levels, grades, tracks, schools CRUD (super admin), school levels; Redis cache for reference data | backend-developer | S1-T09 | FR-ADM-001/008, NFR-SCALE-05 | TC-002-01 passes; cache cleared on change |
| S1-T12 | Audit service (same transaction, hash chain) used by auth, users, roles | backend-developer | S1-T05 | FR-OPS-001, ADR-005 | Audited actions write rows; UPDATE / DELETE denied |
| S1-T13 | Rate limiting (Bucket4j + Redis) and idempotency-key filter | backend-developer | S1-T03, S1-T07 | NFR-SEC-RATE, ADR-007 | Login limits; same key → same response |
| S1-T14 | Frontend: login page, first-login password change, role-based layout + menus (teacher phone-first), language switch, `formatNumber` (០–៩), error display from `code` | frontend-developer | S1-T02, S1-T08 | FR-AUTH-001/003/008/009, NFR-USE-05 | E2E login → menu (Chrome + Android emulation) |
| S1-T15 | Frontend: super admin screens for schools; director screens for users and roles | frontend-developer | S1-T10, S1-T11, S1-T14 | FR-ADM-001/002 | Create school + director account through UI |
| S1-T16 | Observability: Micrometer / Prometheus metrics, OpenTelemetry tracing, health endpoints (internal), Grafana starter dashboard | backend-developer | S1-T01 | FR-OPS-003, NFR-OPS-MON | Metrics visible on dev |
| S1-T17 | Infra: Helm charts (web, api, worker), dev cluster deploy from CI, secrets from Vault / encrypted secrets | architect + backend-developer | S1-T04 | ADR-002, ADR-004 | Merge to main deploys to dev |
| S1-T18 | Synthetic data generator (Khmer names, fake IDs) for schools / users — first version | qa-engineer | S1-T05 | TEST-PLAN §8 | Generates 10 schools + users |
| S1-T19 | Sprint 1 QA: integration + E2E for login flows, coverage report, 7-dimension self-evaluation | qa-engineer | All | TEST-PLAN §3–4 | Coverage ≥ 80 / 70; score ≥ 90 |

## 2. Task DAG

```mermaid
flowchart LR
  T01[T01 backend skeleton] --> T03[T03 local stack] --> T05[T05 Flyway baseline]
  T02[T02 frontend skeleton] --> T04
  T01 --> T04[T04 CI]
  T01 --> T07[T07 errors / i18n / logging]
  T01 --> T16[T16 observability]
  T05 --> T06[T06 H2 schema]
  T05 --> T12[T12 audit]
  T05 --> T18[T18 test data]
  T05 & T07 --> T08[T08 auth]
  T03 & T07 --> T13[T13 rate limit / idempotency]
  T08 --> T09[T09 authorization + RLS]
  T09 --> T10[T10 users & roles API]
  T09 --> T11[T11 schools & reference API]
  T02 & T08 --> T14[T14 login + layout UI]
  T10 & T11 & T14 --> T15[T15 admin screens]
  T04 --> T17[T17 Helm + dev deploy]
  T15 & T17 & T06 & T12 & T13 & T16 & T18 --> T19[T19 Sprint QA]
```

## 3. Needed From the PM in Sprint 1

- [ ] Access to the GitHub organization / repository for CI.
- [ ] A dev environment (3 VMs or equivalent) in the data center, or a temporary dev cluster.
- [ ] Pilot school contacts to start collecting EXT-003 / EXT-004 (tracks, calendar) for Sprint 2.
