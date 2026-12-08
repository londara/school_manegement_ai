# Sprint 4 Log — Scores and Ranking

> **Sprint**: 4 (weeks 11–12) · **Plan**: [sprint-4-tasks.md](../design/sprint-4-tasks.md) (AGREED by PM 2026-12-08)
> **Tracking**: flow project *Daily Work* (1037205) — Sprint 4 Parts A–D
> **Status**: IN PROGRESS — Part A ✅ (CI green on `85135b6`); Part B built and tested locally (2026-12-08), CI pending

---

## Part A — Data model, rules as settings, Sprint 3 follow-ups (2026-12-08)

| Task | Status | Evidence |
|---|---|---|
| S4-T01 Scores data model | ✅ Built (CI pending) | `V70`: <ul><li>result rules as settings: `score_decimals` 2, `result_absent_counts_as_zero` true, `result_rank_ties` SKIP, semester and year weights 1,1 (PM 2026-12-08)</li><li>**per-school lock** `assessment_period_locks` (AMB-002); `assessment_periods.is_locked` marked unused</li><li>`score_sheets` (one per class, period, subject; `version` for whole-sheet saves), `scores` (score numeric(6,2) or absent, never both, never negative; one per student, subject, period), `student_results` (PERIOD / SEMESTER / YEAR, total, average, %, rank within class size, mention)</li><li>all three **partitioned by academic year**, with default partitions; `ensure_year_partitions(year)` creates every year-partitioned table's partition (the V68 name `ensure_attendance_partitions` still works); `CalendarService.createYear` and the synthetic data call it</li><li>a period must belong to the sheet's / result's year (composite foreign keys)</li><li>**trigger** refuses inserts, updates and deletes of scores and sheets while the period is locked for that school (`PERIOD_LOCKED`), with owner rights so RLS never hides a lock</li><li>RLS per school on all four tables</li></ul>H2 copy. Applied on PostgreSQL 18. New `PostgresMigrationTest.scoresArePartitionedLockedPerSchoolAndLimitedToTheSchool`: partitions, checks, duplicate, wrong-year period, lock for school A only (B still saves), unlock, RLS through the app role (cannot lock or write for another school), no DDL for the app role |
| S4-T02a Server-date build rule (RA-3-01) | ✅ Done | `SchoolTimeRuleTest` scans `src/main/java`: any `LocalDate.now(…)` (or `LocalDateTime`, `ZonedDateTime`, `YearMonth` … `.now`), `ZoneId.systemDefault()` or `TimeZone.getDefault()` outside `SchoolTime.java` fails the build. Tested with planted calls (found) and comments / `Instant.now(clock)` (ignored) |
| S4-T02b Review checklist (RA-3-02, RA-3-07) | ✅ Done | Backend README §7 items 7–9: dates via `SchoolTime`; no slow work inside a transaction; security counters in one SQL statement and load scripts that fail when they did no work |
| S4-T02c Synthetic scores | ✅ Done (CI pending) | `scores.mjs`, option `--scores`: subjects `SYN-…` (Khmer and maths ×2, PE not counted, max 10 primary / 50 secondary) as the curriculum of grades / tracks **without one** (a real curriculum is never changed); semesters 1–2; the December test and the semester 1 exam; one statement per test and grade (sheets → their scores); quarter points 30–100 % of the max; ~5 % absent; never locks. 7 new tests (testdata 25 pass). Loaded twice into a fresh PostgreSQL 18 database migrated to V70: 3,600 scores (= 300 students × 6 subjects × 2 tests, once), 5.4 % absent, none in the default partition. CI loads it and checks `scores=3600`, `absent=ok`, `locks=0` |

### Decisions in Part A

| Item | Decision | Reason |
|---|---|---|
| Score sheets as a table | One row per class, period and subject, holding `version` | Whole-sheet saves with optimistic locking (like attendance sessions); a cheap completion overview |
| Locked period in the database too | Trigger on `scores` and `score_sheets` | BR-034 holds even if a future code path forgets the check |
| Score ≤ max | Checked by the service, not the database | The max depends on the class's grade and track (curriculum) |
| Synthetic curriculum | Only where a grade / track has none | Never overwrite the real curriculum once the PM provides it (EXT-001) |

### Results

| Check | Result |
|---|---|
| Backend `mvnw verify` (H2 + PostgreSQL 18) | **194 tests, 0 failures**; coverage gates pass |
| Testdata `node --test` | 25 pass |
| CI on `85135b6` | ✅ CI (incl. synthetic scores `scores=3600`), Security, CodeQL, Deploy |

## Part B — Score and result APIs (2026-12-08)

| Task | Status | Evidence |
|---|---|---|
| S4-T03 Score sheet | ✅ Built (CI pending) | `ScoreService` / `ScoreController`: <ul><li>API-SCO-01 sheet: students active at the end of the period (enrolled by then, not left before), current score / `isAbsent`, max for the class's grade and track, decimals, lock state, `version`, `editable` + reason</li><li>API-SCO-02 whole-sheet save in one transaction with `version`; only changed rows are written; students of the sheet not sent lose their score; corrections audited with before / after of the changed rows only</li><li>rules: `SCORE_OUT_OF_RANGE` (row errors `scores[i].score` MIN_VALUE / MAX_EXCEEDED), `SCORE_TOO_MANY_DECIMALS` (setting `score_decimals`), `SCORE_WITH_ABSENT`, `SCORE_REQUIRED`, duplicate row, `STUDENT_NOT_IN_CLASS`, `SUBJECT_NOT_IN_CURRICULUM`, `PERIOD_WRONG_YEAR`, `PERIOD_LOCKED` (also when the database trigger fires), `NOT_ASSIGNED_TO_SUBJECT` (subject teacher of the class or homeroom teacher; `SCORE_APPROVE` of the school may enter any subject)</li><li>API-SCO-03 completion overview (curriculum subjects × entered / absent / missing / complete) in two queries; API-SCO-04 a student's scores of a year</li></ul>Row checks are a pure static method shared with the Excel import (T08). Error codes A.9 in the three message files (Khmer digits) |
| S4-T04 Lock per school | ✅ Built (CI pending) | `PeriodLockService`: API-CAL-06/07 at `/schools/{schoolId}/assessment-periods/{id}/lock` and `/unlock` (paths updated in API_REQUIREMENTS); `SCORE_APPROVE` of that school; lock twice = no change; unlock needs a reason (≤ 500); both audited (unlock reason in the audit row). `GET /academic-years/{id}/assessment-periods?schoolId=` shows that school's lock (the national calendar stays cached; locks are one small query) |
| S4-T05 Calculation | ✅ Built (CI pending) | <ul><li>**Pure core** `ResultCalculator` (BigDecimal, HALF_UP, no database): period, semester, year, ranks (SKIP / DENSE), mention; refuses missing scores (`IncompleteScoresException`)</li><li>**Job** `RESULT_CALCULATION` (`ResultService`): API-RES-01 (class) / 02 (school) → 202 + job; `PERIOD_NOT_LOCKED` unless every period used is locked for the school (new catalog code, added to API_REQUIREMENTS A.10); one calculation per school (Redis key, `CALCULATION_IN_PROGRESS`, freed when the job ends, 30 min TTL); each class read in a short read-only transaction, calculated outside, written in a short one that replaces the class's rows (idempotent); a class job with missing scores fails with `SCORES_INCOMPLETE` naming the subjects; a school job skips incomplete classes and lists them in the summary</li><li>**Ranking list** API-RES-03: rank / class size, total, average, percent, mention, one query</li></ul> |

### Decisions in Part B

| Item | Decision | Reason |
|---|---|---|
| Who is on a sheet | Enrolled by the period's last day and not left before it (monthly test: end of its month inside the semester; exam: end of the semester) | Same rule decides who is ranked (PM: every active student) |
| Semester / year inputs | Recalculated from scores, not from stored period results | No ordering dependency between calculations; same locked scores give the same answer |
| A student without the exam | No semester result (and so no year result); without monthly tests the exam alone counts | Formula BR-035 needs the exam; to confirm with the PM's official sheet (T10) |
| Rounding | Averages / percents / totals rounded HALF_UP to `score_decimals` at the end of each level; the semester uses the rounded period averages | As on paper sheets; known-answer tests pin it |
| `PERIOD_NOT_LOCKED` | New error code (409) | "Calculate only after lock" (plan §3) needed a message; added to the catalog |

### Part B tests

| Test | What it proves |
|---|---|
| `ResultCalculatorTest` (9) | Known answers: coefficients, uncounted subject, absent = 0 and the other setting, HALF_UP at .005 (10.005 → 10.01), ties 1, 2, 2, 4 and dense, ties made by rounding (12.5025 / 12.4975), semester / year formulas incl. weights, band edges 49.99 / 50 / 64.99 / 65 / 100, settings parsing |
| `ScoreRulesTest` (4), `PeriodEndTest` (2) | Row rules; last day of a period |
| `ScoreApiIntegrationTest` (6) | Every save rule, version conflict, audited corrections (changed rows only), assignment, other school 404, lock / unlock / reason / audit, other school unaffected, period list per school, overview |
| `ResultApiIntegrationTest` (4) | End to end with hand-computed values: PERIOD ranks 1, 2, 2, 4 + mentions, absent = 0, idempotent recalculation, lock required, missing scores fail the job, director only, one calculation per school, SEMESTER (17.00 / 13.50 / 12.00 / 4.50) and YEAR (18.50 / 16.75 / 16.00 / 12.25) for the whole school with an incomplete class skipped |
| `PostgresApiIntegrationTest` (+1) | Through the app role on PostgreSQL 18: save, year partitions, overview, lock → `PERIOD_LOCKED`, period list per school, other school 404, calculation job in system scope writes `student_results_y…`, ranking |

### Part B results

| Check | Result |
|---|---|
| Backend `mvnw verify` (H2 + PostgreSQL 18) | **220 tests, 0 failures**; coverage 94.3 % lines / 78.9 % branches (gates 80 / 70); `ResultCalculator` 100 % lines |
| Timing targets (save p95 ≤ 300 ms, one school's calculation ≤ 5 s) | Measured with the load test in S4-T09 |
