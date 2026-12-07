# Sprint 3 Task List — Attendance

> **Sprint**: 3 (weeks 9–10) · **Plan**: [DEV-PLAN §4.2](DEV-PLAN.md) — E5
> **Goal**: a teacher takes the day's attendance for a class on a phone in **under 1 minute**; the director sees which classes have and have not taken attendance today; monthly absence totals exist for the report book; first load test.
> **Requirements**: FR-ATT-001..006 · BR-020..026 · NFR-PERF-02/03 · NFR-SCALE-02/04 · AMB-001 (3-day window) · EXT-006 (once per day)
> **Status**: **AGREED** (PM, 2026-12-07 — "Start Part A")
> **PM decisions (2026-12-07)**: school days **Monday–Saturday** (a setting) + a **national holiday list** kept by the super admin; attendance on Sundays / holidays is refused and monthly totals count school days only · first load test **on the developer PC + CI, scaled down** (full size waits for a staging server)
> **Carried over from Sprint 2**: fixes from the first full CI run · RA-2-01 API tests on PostgreSQL · RA-2-02 coverage by pattern · RA-2-03 idempotent-job checklist · k6 load test · RISK-022 virus scan
> **Not in Sprint 3**: Telegram absence alerts to parents (FR-ATT-007 → Sprint 6) · parent / student view of attendance (Sprint 5) · per-session (morning / afternoon) attendance (BR-020: per day; the column stays for later)

---

## 1. Tasks

### Part A — CI follow-up and attendance data model

| ID | Task | Owner (agent) | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S3-T01 | First full CI run: fix everything it finds (PostgreSQL tests, E2E on Chrome + Android); turn on the Dependency graph and branch protection on `main` (PM); triage the 5 Dependabot PRs (minor updates merged, major ones planned) | qa-engineer + Leader | — | ADR-008 §5, RA-1-03 | CI green on `main`; branch protection requires `backend`, `frontend`, `e2e`, `security` |
| S3-T02 | RA-2-01: API integration tests on **PostgreSQL** in CI (role `sms_app`, RLS on): imports with class column, students across schools (duplicate code → 409), staff transfer lookup, class lists, attendance save / read | qa-engineer | S3-T01 | RA-2-01, NFR-SEC-ACCESS | New `*PostgresIT` run in CI and fail if skipped |
| S3-T03 | RA-2-02 / RA-2-03: frontend coverage by pattern (`src/components/**`, `src/app/**`); job checklist "writes → `recordResult`" in ADR-007 and the review checklist | frontend-developer + Leader | — | RA-2-02/03 | Config + docs changed; gates still green |
| S3-T04 | Flyway (from **V68**): `school_week_days` setting (Mon–Sat), `holidays` (date, names, national), `attendance_sessions` (one per class per date, `session` = FULL_DAY) and `attendance_records` (only late / absent), **partitioned by academic year**, RLS, H2 copy | data-model-designer → backend-developer | — | DB §4.9, BR-020/021, NFR-SCALE-04 | Migrates on PostgreSQL 18; partition per year; RLS test; H2 tests pass |

### Part B — Attendance APIs

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S3-T05 | School days + holidays: settings API (super admin), holiday list per year (cached 24 h), `isSchoolDay(date)` used by attendance and summaries | backend-developer | S3-T04 | PM decision 2026-12-07, FR-ATT-004 | Sunday / holiday refused; cache cleared on change; tests |
| S3-T06 | Attendance sheet: API-ATT-01 (every ACTIVE student on that date, PRESENT by default, "already taken" + version) and API-ATT-02 (PUT replaces the late / absent list in one transaction, idempotent, `version`). Rules: assigned teacher only (homeroom or subject, BR-023), today + 3 days back for teachers / any date in the year for the director (BR-025), no future / outside-year / non-school day (BR-024), only students enrolled on that date (BR-026), corrections audited with before / after (first entry not) | backend-developer + security-auditor | S3-T04, S3-T05 | FR-ATT-001..004, BR-020..026, API A.8 codes | Integration tests for every rule; save p95 ≤ 300 ms locally |
| S3-T07 | Director daily status API-ATT-03 (classes taken / not taken, absence counts, one query per school), student range API-ATT-04 (max one year), monthly summary API-ATT-05 (per student: late / with permission / without permission, school days only) | backend-developer | S3-T06 | FR-ATT-005/006, NFR-PERF-02 | Tests incl. a class with no attendance and a student who joined mid-month |

### Part C — Screens

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S3-T08 | **Teacher attendance screen, phone-first**: from "My classes" → today's sheet, everyone present by default, one tap cycles a student late → with permission → without permission → present, optional note, sticky Save, "already taken" banner, date picker limited to the allowed window, works on a slow connection (retries with the same Idempotency-Key) | frontend-developer | S3-T06 | FR-ATT-001..003, NFR-USE-03 | Component tests; E2E on Android: 40-student class, 3 marks, saved in < 1 min |
| S3-T09 | Director screens: daily status (taken / not taken, counts, link to the sheet), monthly summary per class (Khmer digits, printable), holiday list + school-week setting (super admin) | frontend-developer | S3-T05, S3-T07 | FR-ATT-005/006 | Component tests; Khmer / English |

### Part D — Load, security, QA

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S3-T10 | Synthetic data: attendance history (a few weeks of sessions + ~5 % absences) for the load test and reports | qa-engineer | S3-T04 | TEST-PLAN §8 | Generator tests; loads in CI |
| S3-T11 | **First load test (k6)**: morning attendance — open sheet + save — at a scaled-down rate on this PC and as a short smoke in CI; report p95 / p99 / errors and what they mean for 100,000 teachers / hour (NFR-SCALE-02) | qa-engineer | S3-T06, S3-T10 | NFR-PERF-02/03, NFR-SCALE-02 | `src/infra/load/` script + report in the sprint log; CI smoke fails above the p95 limits |
| S3-T12 | RISK-022: virus-scan hook for uploads — `VirusScanner` interface, ClamAV client (servers), no-op on the PC; upload refused with `FILE_REJECTED` when infected | backend-developer + security-auditor | — | RISK-022, NFR-SEC-INPUT | Tests with the EICAR test string; Helm values for the ClamAV address |
| S3-T13 | Sprint 3 QA: E2E "teacher takes attendance on Android → director sees it as taken → monthly summary", coverage, 7-dimension self-evaluation, retro | qa-engineer | All | TEST-PLAN §3–4 | Coverage ≥ 80 / 70; score ≥ 90 or escalation |

## 2. Task DAG

```mermaid
flowchart LR
  T01[T01 CI follow-up] --> T02[T02 PostgreSQL API tests]
  T04[T04 attendance tables] --> T05[T05 school days + holidays]
  T04 & T05 --> T06[T06 attendance sheet API]
  T06 --> T07[T07 daily status + summaries]
  T06 --> T08[T08 teacher screen]
  T05 & T07 --> T09[T09 director screens]
  T04 --> T10[T10 synthetic attendance]
  T06 & T10 --> T11[T11 k6 load test]
  T02 & T03 & T08 & T09 & T11 & T12 --> T13[T13 Sprint QA]
```

## 3. Design notes

- **Two tables, no row for present students** (DB §4.9): ~1 row per class per day + only the absent / late students — a few million rows a year instead of ~600 million.
- **Partitioned by academic year** (NFR-SCALE-04): the current year stays small and fast; old years can be archived after 5 years (retention, BUSINESS-REQUIREMENTS).
- **Never cached while being entered** (NFR-SCALE-05); the holiday list is cached.
- **Save is one transaction**: upsert the session (with `version`), replace the late / absent rows, audit only corrections. Idempotency-Key makes a repeated tap on a bad connection harmless.
- **Who may save**: teachers only for classes they teach or are homeroom of (checked against `teaching_assignments` / `classes.homeroom_staff_id` through their staff record); the director (`ATTENDANCE_TAKE` at school scope) for any class of the school.

## 4. Needed From the PM in Sprint 3

- [ ] Repository settings: turn on **Dependency graph** (Settings → Security) and branch protection for `main`; decide whether the repository stays **public**.
- [ ] National holiday list for the pilot school year (or approval to pre-fill the official Cambodian public holidays for 2025-2026, to be checked by you).
- [ ] Confirm the school week (Monday–Saturday) matches the pilot schools.
