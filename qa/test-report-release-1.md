# QA Test Report — Release 1 (Quality phase, before G3)

> **Author**: qa-engineer agent
> **Date**: 2026-12-14
> **Scope**: Release 1 (Sprints 1–7), branch `dev` at `a9dbbf6`
> **Inputs**: [TEST-PLAN.md](../docs/design/TEST-PLAN.md), [REQUIREMENTS-SPEC.md](../docs/requirements/REQUIREMENTS-SPEC.md), [requirements-matrix.csv](../docs/requirements/requirements-matrix.csv), [API_REQUIREMENTS.md](../docs/plans/API_REQUIREMENTS.md), sprint logs S1–S7
> **Verdict**: **CONDITIONAL** (conditions in §11)

---

## 1. Summary

| Item | Result |
|------|--------|
| Backend tests (JUnit 5, H2, local run) | **344 run / 315 passed / 0 failed / 0 errors / 29 skipped** (68 test classes, 81 s) |
| Backend tests (CI, with PostgreSQL 18, Redis, Chromium) | **344 / 344 passed, 0 skipped** (CI run 48518391096, commit `a9dbbf6`) |
| Frontend unit / component tests (Vitest) | **473 / 473 passed** in 99 files (local and CI identical) |
| Frontend type check and lint | `tsc --noEmit` 0 errors · `eslint .` 0 errors, 0 warnings |
| Synthetic data generator tests (`node --test`) | **36 / 36 passed** (local and CI) |
| E2E (Playwright, CI only) | **24 passed / 0 failed / 9 skipped by design** (16 scenarios × desktop + Android, plus setup) |
| Load (k6) | CI smoke: **PASS** (all thresholds). Full-size runs: **partly measured on a developer PC; national-scale and staging runs not done** (§6) |
| Accessibility (WCAG 2.1 AA) | **Not tested automatically** — no axe-core or Lighthouse anywhere (§7) |
| Security tests | Separate report (security-auditor, Skill 05) |
| Parity | Not applicable (new system) |
| Flaky tests | None open; Playwright `retries: 0` (§9) |
| **Overall** | **CONDITIONAL** |

## 2. Coverage

### 2.1 Against TEST-PLAN §3

| Metric | Result (local run, H2) | Target | Pass |
|--------|-------------------------|--------|------|
| Backend line coverage | **93.3 %** (9,043 / 9,689) | ≥ 80 % | PASS |
| Backend branch coverage | **77.1 %** (3,165 / 4,104) | ≥ 70 % | PASS |
| Backend method coverage | **94.8 %** (2,120 / 2,237) | ≥ 85 % | PASS |
| Core domain (see 2.3) | 96.7–100 % lines | ≥ 95 % | PASS on lines; not enforced by the build (§10) |
| Frontend lines (lib, hooks, components, app) | **93.92 %** (3,231 / 3,440) | ≥ 70 % (vitest gate set at 80 %) | PASS |
| Frontend branches | **86.29 %** (3,136 / 3,634) | gate 70 % | PASS |
| Frontend statements / functions | 92.44 % / 89.58 % | gate 80 % / 70 % | PASS |

The JaCoCo gate in `pom.xml` (line ≥ 0.80, branch ≥ 0.70, whole bundle) passed locally and in CI. The local figures leave out the 29 PostgreSQL / Redis / Chromium tests, so CI coverage is at least as high.

### 2.2 Backend coverage by module (local run)

| Module | Lines | Branches | Methods | Notes |
|--------|-------|----------|---------|-------|
| academic | 98.8 % | 86.7 % | 96.6 % | |
| attendance | 97.0 % | 86.0 % | 97.0 % | |
| audit | 96.4 % | 84.2 % | 100 % | |
| auth | 96.8 % | 80.2 % | 95.4 % | |
| classes | 94.6 % | 84.6 % | 94.7 % | |
| communication | 91.7 % | 72.7 % | 96.9 % | |
| exam | 91.7 % | **67.3 %** | 92.9 % | branch below 70 % |
| family | 98.5 % | 80.0 % | 95.3 % | |
| history | **86.3 %** | **63.2 %** | 89.9 % | lowest module; branch below 70 % |
| jobs | 85.8 % | 73.4 % | 96.5 % | |
| org | 90.8 % | **66.2 %** | 94.9 % | branch below 70 % |
| people | 95.8 % | 76.4 % | 93.2 % | |
| report | 87.5 % | 72.1 % | 87.8 % | |
| retention | 92.2 % | 80.0 % | 91.7 % | |
| scores | 96.4 % | 82.5 % | 97.7 % | |
| shared | 92.9 % | 79.6 % | 92.7 % | |
| transfer | 93.8 % | 78.5 % | 94.4 % | |
| **Total** | **93.3 %** | **77.1 %** | **94.8 %** | |

Three modules (history, org, exam) are below 70 % branches on their own. The gate is for the whole bundle, so the build still passes. Part of the gap is PostgreSQL-only code that runs only in CI.

### 2.3 Core domain classes (TEST-PLAN §3: ≥ 95 %)

| Class | Lines | Branches |
|-------|-------|----------|
| `scores.domain.ResultCalculator` (averages, coefficients, ranking, ties, mention bands) | 100 % (83/83) | 97.7 % (43/44) |
| `ResultCalculator.Settings` | 100 % | 94.4 % |
| `attendance.application.AttendanceService` (3-day rule, dates, enrollment) | 96.7 % (205/212) | 86.0 % |
| `shared.security.AccessScope` (scope checks) | 100 % (22/22) | 79.2 % (19/24) |
| `shared.db.ScopedJpaTransactionManager` (RLS scope) | 93.3 % | 93.8 % |

## 3. Unit and integration tests (backend, local run)

| Module | Tests | Pass | Fail | Skipped | Notes |
|--------|-------|------|------|---------|-------|
| academic | 5 | 5 | 0 | 0 | |
| attendance | 4 | 4 | 0 | 0 | long scenario tests (rules for dates, assignments, students) |
| audit | 6 | 6 | 0 | 0 | |
| auth | 44 | 44 | 0 | 0 | lockout, refresh rotation + reuse, password rules |
| classes | 6 | 6 | 0 | 0 | |
| communication | 52 | 52 | 0 | 0 | Telegram link, alerts, password reset, announcements |
| db | 32 | 6 | 0 | **26** | PostgreSQL tests (RLS, partitions, constraints) |
| exam | 2 | 2 | 0 | 0 | |
| history | 2 | 2 | 0 | 0 | |
| jobs | 27 | 27 | 0 | 0 | |
| org | 8 | 8 | 0 | 0 | |
| people | 12 | 12 | 0 | 0 | |
| report | 7 | 7 | 0 | 0 | |
| retention | 2 | 2 | 0 | 0 | |
| scores | 56 | 55 | 0 | **1** | Chromium PDF timing test |
| shared | 71 | 69 | 0 | **2** | Redis eviction tests |
| transfer | 8 | 8 | 0 | 0 | |
| **Total** | **344** | **315** | **0** | **29** | CI: 344 / 344 passed |

Integration tests are `@SpringBootTest` + MockMvc on H2, plus `PostgresApiIntegrationTest` / `PostgresMigrationTest` on the `sms_test` database in CI. There is no separate failsafe phase (no `failsafe-reports`); all tests run in surefire.

### 3.1 Domain tests from TEST-PLAN §11

| Test | Status | Where |
|------|--------|-------|
| Ranking and averages, known answers (coefficients, ½ + ½, ties 1, 2, 2, 4) | Covered with **synthetic** known-answer sheets | `src/backend/src/test/resources/known-answer-sheets`, `ResultCalculator` tests; official sheet comparison is a carry-over (§8) |
| Mention bands (gaps / overlaps / not reaching 100) | Covered | curriculum / result tests |
| Attendance rules (3-day rule, future dates, enrollment dates, once per day) | Covered | `AttendanceApiIntegrationTest.rulesForDatesAssignmentsAndStudents` |
| Idempotency (same key twice → one change) | Covered for the shared filter (`UserAdminIntegrationTest`) and the frontend retry (`attendance-sheet.test.tsx`); **no backend test sends the same key twice to the attendance or score save** | gap G-8 |
| Scope isolation (other school / child → 404) | Covered (RLS tests per role on PostgreSQL in CI, scope tests on H2) | `PostgresMigrationTest`, module tests |
| Khmer digits (UI, PDF, Telegram, errors) | Covered | Telegram / history / exam tests, frontend tests, E2E 8 / 10 / 12 |
| Retention jobs | Covered | `RetentionIntegrationTest`, `PostgresApiIntegrationTest` (append-only login history) |
| Audit (one row per action; UPDATE / DELETE rejected) | Covered | `AuditServiceTest`, `AuditViewIntegrationTest`, PostgreSQL tests |
| Contract: OpenAPI spec diff vs API_REQUIREMENTS (TEST-PLAN §1.2) | **Not automated.** `OpenApiIntegrationTest` only checks the docs switch | gap G-7 |

## 4. Requirements → tests

Method: (1) IDs in `// req:` comments and test names, (2) for each endpoint in API_REQUIREMENTS, a search for its path in backend tests, Vitest tests, Playwright tests and k6 scripts, (3) manual check of requirements with no ID reference.

### 4.1 Functional requirements (requirements-matrix.csv)

| Area | FRs in scope (Must/Should/Could) | Tagged in tests | Untagged but tested (checked by hand) | Not tested |
|------|------|------|------|------|
| AUTH | 9 | 7 | FR-AUTH-004 (`refreshRotatesAndReuseRevokesTheSession`), FR-AUTH-009 (`preferredLanguage` in `AuthFlowIntegrationTest`, E2E 5) | — |
| ADM | 8 | 8 | | — |
| STU | 8 | 7 | FR-STU-007 (`HistoryIntegrationTest`, prior-education import) | — |
| CLS | 6 | 6 | | — |
| ATT | 7 | 4 | FR-ATT-002 / 003 / 004 (`AttendanceApiIntegrationTest`: assignment, 3-day window, future / out-of-year dates, enrolled-on-date) | — |
| SCO | 5 | 4 | FR-SCO-002 (`ScoreApiIntegrationTest`: `NOT_ASSIGNED_TO_SUBJECT`) | — |
| RES | 6 | 6 | | — (official sheet comparison pending, §8) |
| PAR | 5 | 5 | | — |
| COM | 3 | 3 | | — |
| TRF | 5 | 3 | FR-TRF-002 (accept / reject / cancel in `TransferIntegrationTest`, E2E 15), FR-TRF-004 (letter number, `TransferIntegrationTest`) | — |
| RPT | 5 | 3 | FR-RPT-003 / 004 (province / national dashboards, dropouts in `ReportIntegrationTest`) | — (EXT-010 district form layout pending, §8) |
| OPS | 3 | 3 | | — |
| AI (Won't), WONT-001..007 | 0 (Won't) | — | — | Not applicable |

**Every Must / Should / Could functional requirement has at least one automated test.** 13 of them have no ID tag in the tests (traceability gap only, G-10).

### 4.2 API endpoints (API_REQUIREMENTS.md, 148 endpoints)

| Group | Count | Result |
|-------|-------|--------|
| Phase 1 endpoints with at least one test | **127 / 129** | Found in backend tests (most), Vitest, Playwright and / or k6 |
| Phase 1 endpoints **not implemented and not tested** | 2 | **API-SCH-06** `POST /schools/import` (bulk school import) and **API-STU-02** `GET /students/lookup` (cross-school lookup). No controller mapping exists. Transfers find the student through `API-TRF-02 ?studentCode=` instead (ADR-011). Needs a PM decision: descope in API_REQUIREMENTS or implement (G-6) |
| Phase L (later) / Phase 2 (AI) without tests | 6 | API-AUTH-12, API-STU-14, API-TRF-06, API-AI-01..03 — out of release 1, as planned |

### 4.3 Non-functional requirements

| NFR | Automated test? | Notes |
|-----|-----------------|-------|
| NFR-PERF-01..03, 05 | k6 (developer PC + CI smoke) | §6 |
| **NFR-PERF-04** Search p95 ≤ 300 ms | **No** | No k6 script calls a search (student / staff `q=`, pg_trgm Khmer). G-4 |
| NFR-SCALE-01, 02, 04 | Partly (k6, generator) | 10,000-school reads pending (§6) |
| NFR-SCALE-03 stateless / horizontal | Review only | Not load-tested with more than one backend |
| NFR-SCALE-05 cache rules | Integration (Redis eviction tests in CI) | |
| NFR-SEC-* (7 of 9 tagged) | Integration + security review | NFR-SEC-CHANNEL (TLS, HSTS, CORS, webhook secret): no test checks response security headers; left to the security audit and ZAP. NFR-SEC-MFA is "Could", not built |
| NFR-USE-02 attendance < 1 min | E2E 7 (40 students, timed) | Untagged |
| NFR-USE-04 modern UI | Review only | |
| NFR-COMPAT-01 low-end Android + 2 latest browsers | Partly | E2E on Chrome desktop and Pixel 7 emulation only; no Firefox / Safari / Edge, no low-end device or CPU throttling |
| NFR-COMPAT-02 slow 3G / 4G | **No** | No network-throttled test |
| NFR-COMPAT-03 Telegram official apps | Mock Bot API only | Real-app check is manual |
| NFR-AVAIL-01..03, NFR-OPS-BACKUP / MAINT | Ops (not automated tests) | Restore test belongs to the operations checklist |
| NFR-AVAIL-04 core works without Redis / Telegram | Partly | Telegram sender failure tested; no test runs the core with Redis down |
| NFR-OPS-DOC OpenAPI in sync | **No** | See G-7 |

### 4.4 E2E (TEST-PLAN §7 top 5)

| # | Plan scenario | Playwright | CI result (run 48518391096) |
|---|---------------|-----------|-----------------------------|
| 1 | Teacher on a phone saves morning attendance (incl. retry) | E2E 7 (Android) | PASS |
| 2 | Scores → lock → calculate → publish → PDF | E2E 8, 9, 10 (Android) | PASS |
| 3 | Parent links Telegram (mock), absence alert, report book in Khmer digits | E2E 12 (+ 13, 14) (Android) | PASS |
| 4 | Transfer between two schools keeps the same student and history | E2E 15 (desktop) | PASS |
| 5 | School setup: school, users, curriculum, import students | E2E 1 (setup), 3, 6 | PASS |
| — | Extra: login flows, promotion, dashboards / enrollment report | E2E 2, 4, 5, 11, 16 | PASS |

E2E 7–14 run only in the Android project ("phone-first") and E2E 15 only in desktop (it moves a student once). This is the 9 skipped in CI: 8 on desktop + 1 on Android, all by `test.skip` with a stated reason.

## 5. Regression

| Item | Result |
|------|--------|
| Earlier sprint features (S1–S7) | All 344 backend, 473 frontend, 36 generator tests and 24 E2E pass; no failures |
| Last 4 CI runs on `dev` | Green (48506004657, 48512134140, 48515869776, 48518391096). The red run 48505443038 before them was fixed in the next commit |
| Regression defects found in this phase | 0 |

## 6. Load and performance (k6)

All full runs so far were on **one developer PC** (Windows 11, 16 cores; backend, PostgreSQL 18, Redis and k6 on the same machine) with the synthetic `sms_load` data (100 schools, 1,000 teachers, 30,000 students, 360,000 scores, 22,500 parents). **No staging cluster run has been made**, and no run has used 10,000 schools of student data.

### 6.1 Results recorded in the sprint logs

| Scenario (script) | Load | Result | p95 | Errors | Source |
|-------------------|------|--------|-----|--------|--------|
| Morning attendance (`attendance-morning.js`) | 28/s and 85/s (3×), 2 min each | PASS when warm | sheet 46.8 ms, save 131.7 ms (final code, 85/s, incl. login burst); after logins 8.2 / 26.8 ms | 0 % | S3-T11 |
| — same, cold JVM (first 15 s after start) | 85/s | **FAIL** | sheet 467 ms, save 548 ms | 0 % | S3-T11 (RA-3-05: no deploys 6:30–8:30) |
| Month-end score entry (`scores-month-end.js`) | 85/s after 60 s ramp, 3 min | PASS | sheet 13.7 ms, save 29.8 ms | 0 % | S4-T09 |
| — same, 1,000 logins at once, no ramp | 85/s | **FAIL on logins** | save 278.6 ms | 133 logins "busy" | S4-T09 (Argon2id cost; ~6 logins/s per core) |
| Result calculation (NFR-PERF-05) | 100 schools at once | PASS | 202 Accepted 93–170 ms warm (cold 351 ms ✗) | 0 | S4-T09; ≈ 65 min projected for 10,000 real-size schools (≤ 2 h) |
| Results day, parents (`results-day.js`) | 150/s after ramp, 2 min | PASS | report book 6.9 ms (p99 10.3), other reads ≤ 8.4 ms | 0 % | S5-T11 |
| Report book PDFs | 100 class PDFs | PASS (throughput) | 4.7 s / job, ≈ 95–100 PDFs / min / worker | 0 | S5-T11 |
| Telegram fan-out (`telegram-fanout.js`) | CI smoke only, 108 messages | PASS | webhook 4.8 ms, peak 25 / s, gap per chat ≥ 3.1 s | 0 lost | S6-T11 |
| Nightly refresh / officers' report day / transfer race (`reports-day.js`) | CI smoke only, 10 schools | PASS | dashboards and reports 4–17 ms; accept 31–32 ms; refresh 0.13 h projected (small schools) | 0 wrong; 6 accepted / 6 lost as designed | S7-T12, CI 48518391096 |

The CI smoke in run 48518391096 met every threshold (331 / 331 checks). Its `http_req_failed` of 0.95 % (4 / 421) is the 409s of the transfer race, which the script expects.

### 6.2 NFR-PERF mapping

| NFR | Target | Measured (best evidence) | Verdict |
|-----|--------|--------------------------|---------|
| NFR-PERF-01 cached reads | p95 ≤ 50 ms, p99 ≤ 150 ms | Report book 6.9 / 10.3 ms at 150/s (PC) | PASS at PC scale |
| NFR-PERF-02 normal reads | p95 ≤ 200 ms, p99 ≤ 500 ms | Sheets 8–47 ms warm; dashboards 4–17 ms (smoke) | PASS warm; FAIL in the first seconds after a restart |
| NFR-PERF-03 writes | p95 ≤ 300 ms, p99 ≤ 800 ms | Attendance save 26.8–131.7 ms, score save 29.8 ms | PASS warm; FAIL cold |
| NFR-PERF-04 search | p95 ≤ 300 ms | **Not measured** | OPEN |
| NFR-PERF-05 202 ≤ 200 ms; ranking 10,000 schools ≤ 2 h | 202 in 93–170 ms warm; ranking ≈ 65 min projected | PASS by extrapolation only |

### 6.3 Not yet measured

| # | Item | Status |
|---|------|--------|
| L-1 | S7-T01 full-scale Telegram fan-out on `sms_load` | **Pending** — needs the PM to reset the synthetic users' password (RA-7-01) |
| L-2 | S7-T12 nightly refresh at 100 schools × 300 students, and officers' reads at 10,000 schools (`--summary`) | **Pending** — same blocker |
| L-3 | TEST-PLAN §6 durations (60 min attendance, 30 min score entry) and 2× peak for 10 min on staging | Not done; PC runs were 2–3 min |
| L-4 | Report-book week at national scale (~35,000 req/s, 70,000 peak) | Not done; highest measured rate is 150 home screens/s on one PC |
| L-5 | Ranking for 10,000 schools with real-size schools | Extrapolated from 100 synthetic schools, not run |
| L-6 | Search (NFR-PERF-04) | No script |
| L-7 | More than one backend replica / HPA scaling; login (Argon2id) capacity at the morning peak | Not tested; S3 found ~6 fresh logins/s per core |
| L-8 | Slow-network (3G) page load (NFR-COMPAT-02) | Not tested |

TEST-PLAN §6 says the full national test runs on DC hardware before G3 (RISK-012). That has not happened.

## 7. Accessibility (WCAG 2.1 AA)

TEST-PLAN §1.2 asks for **axe-core in Playwright and Lighthouse on every PR**. Neither exists.

| Check | Automated? | Where |
|-------|-----------|-------|
| axe-core scan (in Playwright or Vitest) | **No** | No `@axe-core/playwright`, `jest-axe` or `vitest-axe` in `package.json`; no `AxeBuilder` in any test |
| Lighthouse accessibility score | **No** | Not in CI (`.github/workflows`) |
| ESLint `jsx-a11y` | Partly | Only the 6 rules that `eslint-config-next/core-web-vitals` turns on: `alt-text`, `aria-props`, `aria-proptypes`, `aria-unsupported-elements`, `role-has-required-aria-props`, `role-supports-aria-props` (as warnings; lint shows 0 warnings). The `recommended` set (labels, keyboard handlers, interactive roles, etc.) is not on |
| Accessible names of controls | Indirectly | Tests query by role and label: 624 `getByRole`, 186 `getByLabel(Text)` uses. A control without an accessible name makes its test fail. S3 fixed missing names this way |
| Language of page (`lang="km"` / `"en"`) | In code, not tested | |
| Live regions / alerts | In code (`role="alert"` ×16, `aria-live` ×2), partly asserted in component tests | |
| Keyboard navigation and focus order | **No** (2 test files use the keyboard) | |
| Colour contrast (light and dark theme) | **No** | |
| Zoom / reflow at 320 px, text resize 200 % | **No** (Pixel 7 viewport only) | |
| Screen-reader check (TalkBack, NVDA) | **No** (manual, not planned) | |
| Khmer script rendering / line height | Visual only (report book layout checklist) | |

## 8. Known carry-overs (not fixed in this phase)

| Item | Status | Test impact |
|------|--------|-------------|
| Official score sheet comparison (S7-T13, EXT-001 / EXT-002) | Only **synthetic** known-answer sheets exist (`src/backend/src/test/resources/known-answer-sheets`) | Ranking / averages are proven against our own reading of the rules, not against an official ministry sheet |
| EXT-010 district form layout (S7-T08) | Plain layout until district samples arrive | Export is tested; the official layout is not |
| m-6 | Waiting for a PM decision | None until decided |
| S7-T01 / S7-T12 full-size load runs | Waiting for the PM password reset (RA-7-01) | §6.3 L-1, L-2 |

## 9. Skipped and flaky tests

### 9.1 The 29 skipped backend tests (local run)

All skips come from `@EnabledIfEnvironmentVariable`; they run and pass in CI, where the services exist.

| Test class | Skipped | Needs | Covers |
|------------|---------|-------|--------|
| `db.PostgresMigrationTest` | 14 | `SMS_TEST_PG_URL` (PostgreSQL) | Flyway on real PostgreSQL, constraints, RLS ("families see only their own children") |
| `db.PostgresApiIntegrationTest` | 12 | `SMS_TEST_PG_URL` | Partitions for a new year, staff moves, transfers, append-only login history |
| `shared.cache.RedisCacheEvictionTest` | 2 | `SMS_TEST_REDIS_HOST` (Redis) | Cache eviction |
| `scores.application.ReportBookHtmlTest` | 1 | `APP_PDF_CHROMIUM_PATH` (Chromium) | 45-student class PDF within the job limit |
| **Total** | **29** | | Matches the expected 29 (PostgreSQL / Redis / Chromium only) |

Local runs therefore do not test RLS or partitions; the developer relies on CI for these (TEST-PLAN §2 says local `sms_test`, which was not configured for this run).

### 9.2 Skipped E2E (CI)

9 of 33 Playwright cases are skipped on purpose (§4.4). No test is skipped because of a defect. `attendance.spec.ts` also skips if no school year contains today; it did not skip in the CI run.

### 9.3 Flaky tests

| Test | History | Status |
|------|---------|--------|
| `ImportIntegrationTest` (job stayed QUEUED) | S3, S4 | Fixed in S4-T11 (microsecond rounding of job times) |
| Fake clamd counted after answering | S3 | Fixed |
| Random district code colliding with gazetteer test (8801) | S6 | Fixed |

None open. Playwright runs with `retries: 0`, so a flaky E2E would show as red, not be hidden.

## 10. Gaps, ordered by risk

| # | Gap | Risk | Why it matters | Suggested action |
|---|-----|------|----------------|------------------|
| G-1 | No national-scale or staging load test (§6.3 L-3..L-5, L-7); TEST-PLAN requires the full run on DC hardware before G3 | **High** | Memory note "performance at 10,000+ schools is top priority". All numbers are from 100 synthetic schools on one PC | Run at least the pending `sms_load` runs (G-2) and the `--summary` 10,000-school reads before G3; plan the DC run before production |
| G-2 | S7-T01 Telegram full run and S7-T12 full runs pending (password reset) | **High** | Fan-out loss / rate limits and nightly refresh time are unproven at size | PM resets the synthetic password (RA-7-01); QA runs both |
| G-3 | No automated accessibility tests (axe, Lighthouse), only 6 lint rules | **High** (requirement in TEST-PLAN, every PR) | WCAG 2.1 AA cannot be shown; parents and teachers use low-end phones | Add `@axe-core/playwright` to the existing E2E pages and Lighthouse CI on key pages; turn on `jsx-a11y` recommended; manual keyboard + contrast check before G3 |
| G-4 | Search (NFR-PERF-04) never measured | Medium-High | pg_trgm Khmer search over national data is a classic slow query | Add a search scenario to k6 on the 10,000-school set |
| G-5 | Cold start and login burst fail NFR-PERF-02/03 (S3, S4) | Medium | Documented with a mitigation (no deploys 6:30–8:30, ramp), not fixed | Keep as an ops rule; confirm with JVM warm-up / readiness gating in staging |
| G-6 | API-SCH-06 (school import) and API-STU-02 (student lookup) are phase 1 but not built or tested | Medium | Spec and system disagree | PM decides: descope in API_REQUIREMENTS or implement + test |
| G-7 | No OpenAPI-vs-API_REQUIREMENTS contract check (TEST-PLAN §1.2, NFR-OPS-DOC) | Medium | Spec drift is not caught | Add a CI step comparing springdoc paths with the API table |
| G-8 | No backend test of "same Idempotency-Key twice → one change" on attendance / score save | Medium-Low | Retry on bad networks is a core design point; only the generic filter and the frontend are tested | One integration test per save endpoint |
| G-9 | Browser and network compatibility (NFR-COMPAT-01/02): only Chrome desktop + Pixel 7 emulation; no throttling | Medium-Low | Target users are on low-end Android and slow networks | Add a throttled Playwright project (CPU 4×, slow 3G) for E2E 7 / 10; manual check on Safari / Firefox |
| G-10 | 13 tested FRs and most API IDs have no `// req:` tag | Low | Traceability only | Add tags when touching those tests |
| G-11 | Branch coverage below 70 % in history (63.2 %), org (66.2 %), exam (67.3 %); core-domain ≥ 95 % not enforced by the build | Low | Bundle gate passes | Add per-package JaCoCo rule for core classes; add error-path tests in these modules |
| G-12 | NFR-AVAIL-04 (core works with Redis down) not tested; NFR-SEC-CHANNEL headers not tested | Low | Covered by review / security audit | One test with Redis unavailable; header check in ZAP baseline |
| G-13 | Ranking verified only against synthetic known-answer sheets | Known carry-over (§8) | | Compare with the official sheet when it arrives |

## 11. Verdict for G3: **CONDITIONAL**

The functional test base is strong: 0 failures across 853 automated tests (344 backend, 473 frontend, 36 generator) plus 24 E2E cases, coverage well above every target, every in-scope functional requirement has at least one test, and no flaky tests are open.

It is not a clean PASS because TEST-PLAN items required before G3 are missing:

| # | Condition | Before G3? |
|---|-----------|-----------|
| C-1 | Run the pending S7-T01 and S7-T12 full-size load runs on `sms_load` (after the PM password reset) and record them against NFR-PERF | Yes |
| C-2 | Add automated accessibility checks (axe-core in Playwright on the E2E pages, at least login, attendance, scores, report book, dashboards) with 0 serious / critical findings, plus a manual keyboard and contrast check | Yes |
| C-3 | PM decision on API-SCH-06 / API-STU-02 (descope or build) | Yes |
| C-4 | PM accepts in writing that the national-scale DC load test (TEST-PLAN §6, RISK-012) and search load (NFR-PERF-04) are done before production instead of before G3 — or they are run | Yes (decision) |
| C-5 | Close carry-overs (official score sheet, EXT-010, m-6) or record PM acceptance | Before production |
| C-6 | Idempotency, OpenAPI contract and throttled-network tests (G-7..G-9) | Next iteration |

If C-1 to C-4 are met, QA recommends PASS.

## 12. Environment

| Env | Used for | Data |
|-----|----------|------|
| Developer PC (Windows 11, JDK 25, Node) | This regression run: backend (H2), Vitest, generator tests | Fixtures, synthetic |
| CI (GitHub Actions, run 48518391096 on `a9dbbf6`) | Backend with PostgreSQL 18 + Redis + Chromium, frontend, Helm, migrations, generator, Playwright E2E (desktop + Android) + k6 smoke | Synthetic (10 schools × 30 students) |
| Developer PC + `sms_load` | Sprint load tests (S3–S5) | Synthetic (100 schools) |
| Staging / DC | Not available yet | — |

No real personal data was used.

---

**qa-engineer sign-off**

| Date | Agent | Note |
|------|-------|------|
| 2026-12-14 | qa-engineer | Regression run locally + CI evidence; verdict CONDITIONAL |
