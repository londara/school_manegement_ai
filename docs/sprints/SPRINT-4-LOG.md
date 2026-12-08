# Sprint 4 Log — Scores and Ranking

> **Sprint**: 4 (weeks 11–12) · **Plan**: [sprint-4-tasks.md](../design/sprint-4-tasks.md) (AGREED by PM 2026-12-08)
> **Tracking**: flow project *Daily Work* (1037205) — Sprint 4 Parts A–D
> **Status**: IN PROGRESS — Part A built and tested locally (2026-12-08), CI pending the next push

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
