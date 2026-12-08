# Sprint 4 Log — Scores and Ranking

> **Sprint**: 4 (weeks 11–12) · **Plan**: [sprint-4-tasks.md](../design/sprint-4-tasks.md) (AGREED by PM 2026-12-08)
> **Tracking**: flow project *Daily Work* (1037205) — Sprint 4 Parts A–D
> **Status**: IN PROGRESS — Part A ✅ (CI green on `85135b6`); Part B ✅ (CI green on `c81d73a`); Part C ✅ (CI pending); Part D in progress

---

## Part A — Data model, rules as settings, Sprint 3 follow-ups (2026-12-08)

| Task | Status | Evidence |
|---|---|---|
| S4-T01 Scores data model | ✅ Done | `V70`: <ul><li>result rules as settings: `score_decimals` 2, `result_absent_counts_as_zero` true, `result_rank_ties` SKIP, semester and year weights 1,1 (PM 2026-12-08)</li><li>**per-school lock** `assessment_period_locks` (AMB-002); `assessment_periods.is_locked` marked unused</li><li>`score_sheets` (one per class, period, subject; `version` for whole-sheet saves), `scores` (score numeric(6,2) or absent, never both, never negative; one per student, subject, period), `student_results` (PERIOD / SEMESTER / YEAR, total, average, %, rank within class size, mention)</li><li>all three **partitioned by academic year**, with default partitions; `ensure_year_partitions(year)` creates every year-partitioned table's partition (the V68 name `ensure_attendance_partitions` still works); `CalendarService.createYear` and the synthetic data call it</li><li>a period must belong to the sheet's / result's year (composite foreign keys)</li><li>**trigger** refuses inserts, updates and deletes of scores and sheets while the period is locked for that school (`PERIOD_LOCKED`), with owner rights so RLS never hides a lock</li><li>RLS per school on all four tables</li></ul>H2 copy. Applied on PostgreSQL 18. New `PostgresMigrationTest.scoresArePartitionedLockedPerSchoolAndLimitedToTheSchool`: partitions, checks, duplicate, wrong-year period, lock for school A only (B still saves), unlock, RLS through the app role (cannot lock or write for another school), no DDL for the app role |
| S4-T02a Server-date build rule (RA-3-01) | ✅ Done | `SchoolTimeRuleTest` scans `src/main/java`: any `LocalDate.now(…)` (or `LocalDateTime`, `ZonedDateTime`, `YearMonth` … `.now`), `ZoneId.systemDefault()` or `TimeZone.getDefault()` outside `SchoolTime.java` fails the build. Tested with planted calls (found) and comments / `Instant.now(clock)` (ignored) |
| S4-T02b Review checklist (RA-3-02, RA-3-07) | ✅ Done | Backend README §7 items 7–9: dates via `SchoolTime`; no slow work inside a transaction; security counters in one SQL statement and load scripts that fail when they did no work |
| S4-T02c Synthetic scores | ✅ Done | `scores.mjs`, option `--scores`: subjects `SYN-…` (Khmer and maths ×2, PE not counted, max 10 primary / 50 secondary) as the curriculum of grades / tracks **without one** (a real curriculum is never changed); semesters 1–2; the December test and the semester 1 exam; one statement per test and grade (sheets → their scores); quarter points 30–100 % of the max; ~5 % absent; never locks. 7 new tests (testdata 25 pass). Loaded twice into a fresh PostgreSQL 18 database migrated to V70: 3,600 scores (= 300 students × 6 subjects × 2 tests, once), 5.4 % absent, none in the default partition. CI loads it and checks `scores=3600`, `absent=ok`, `locks=0` |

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
| S4-T03 Score sheet | ✅ Done | `ScoreService` / `ScoreController`: <ul><li>API-SCO-01 sheet: students active at the end of the period (enrolled by then, not left before), current score / `isAbsent`, max for the class's grade and track, decimals, lock state, `version`, `editable` + reason</li><li>API-SCO-02 whole-sheet save in one transaction with `version`; only changed rows are written; students of the sheet not sent lose their score; corrections audited with before / after of the changed rows only</li><li>rules: `SCORE_OUT_OF_RANGE` (row errors `scores[i].score` MIN_VALUE / MAX_EXCEEDED), `SCORE_TOO_MANY_DECIMALS` (setting `score_decimals`), `SCORE_WITH_ABSENT`, `SCORE_REQUIRED`, duplicate row, `STUDENT_NOT_IN_CLASS`, `SUBJECT_NOT_IN_CURRICULUM`, `PERIOD_WRONG_YEAR`, `PERIOD_LOCKED` (also when the database trigger fires), `NOT_ASSIGNED_TO_SUBJECT` (subject teacher of the class or homeroom teacher; `SCORE_APPROVE` of the school may enter any subject)</li><li>API-SCO-03 completion overview (curriculum subjects × entered / absent / missing / complete) in two queries; API-SCO-04 a student's scores of a year</li></ul>Row checks are a pure static method shared with the Excel import (T08). Error codes A.9 in the three message files (Khmer digits) |
| S4-T04 Lock per school | ✅ Done | `PeriodLockService`: API-CAL-06/07 at `/schools/{schoolId}/assessment-periods/{id}/lock` and `/unlock` (paths updated in API_REQUIREMENTS); `SCORE_APPROVE` of that school; lock twice = no change; unlock needs a reason (≤ 500); both audited (unlock reason in the audit row). `GET /academic-years/{id}/assessment-periods?schoolId=` shows that school's lock (the national calendar stays cached; locks are one small query) |
| S4-T05 Calculation | ✅ Done | <ul><li>**Pure core** `ResultCalculator` (BigDecimal, HALF_UP, no database): period, semester, year, ranks (SKIP / DENSE), mention; refuses missing scores (`IncompleteScoresException`)</li><li>**Job** `RESULT_CALCULATION` (`ResultService`): API-RES-01 (class) / 02 (school) → 202 + job; `PERIOD_NOT_LOCKED` unless every period used is locked for the school (new catalog code, added to API_REQUIREMENTS A.10); one calculation per school (Redis key, `CALCULATION_IN_PROGRESS`, freed when the job ends, 30 min TTL); each class read in a short read-only transaction, calculated outside, written in a short one that replaces the class's rows (idempotent); a class job with missing scores fails with `SCORES_INCOMPLETE` naming the subjects; a school job skips incomplete classes and lists them in the summary</li><li>**Ranking list** API-RES-03: rank / class size, total, average, percent, mention, one query</li></ul> |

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
| CI on `c81d73a` | ✅ CI, Security, CodeQL, Deploy |

## Part C — Score screens and Excel import (2026-12-08)

| Task | Status | Evidence |
|---|---|---|
| S4-T06 Teacher score entry | ✅ Done | Phone-first, Khmer / English: <ul><li>**Scores → class → test → subject**: `/scores` (the teacher's classes, homeroom first), `/scores/classes/{id}` (tests by semester with the school's lock; then the curriculum subjects with "x / y students" and a Complete badge from API-SCO-03), `/scores/classes/{id}/sheet?period=&subject=`</li><li>**Sheet**: one number per student (Khmer or Western digits, "." or ","), an Absent toggle, the max in the header, Enter moves to the next student; problems on the student's own row once the row is left (more than the max, too many decimals, not a number) and the server's row errors (`scores[i]` mapped back to the student); "Complete x / y"; empty rows are not sent (no score yet)</li><li>**Sticky Save**: retries a dropped connection / server error with the same Idempotency-Key (shared `withRetry` in `api.ts`, now used by attendance too); version conflict reloads the sheet; leaving with unsaved scores asks first</li><li>**Read-only** with a banner when the test is locked or the subject is not the teacher's</li></ul>Menu "Scores" now opens `/scores` (was "coming soon") |
| S4-T07 Director screens | ✅ Done | <ul><li>**New API-SCO-03b** `GET /schools/{id}/scores/overview?assessmentPeriodId=`: every class with active students, curriculum subjects and complete subjects in **one query** (a school-wide screen must not make one request per class at 10,000 schools); H2 + PostgreSQL (app role, RLS) tests; added to API_REQUIREMENTS</li><li>`/scores` for `SCORE_APPROVE`: the test (first one not locked by default), each class with "x / y subjects" and Complete / Not complete, links to its subjects and its ranking; nationwide users pick a school</li><li>**Lock** after a confirmation; **unlock** asks for a reason (server field errors shown on it)</li><li>**Calculate results** of this test / the semester / the whole year as a job with a progress bar, then the summary (classes calculated, students, classes skipped with their missing subjects) or the failure; disabled with a hint until the test is locked</li><li>**Ranking list** `/scores/classes/{id}/ranking?type=`: rank / class size (ties shown as 2 / 4, 2 / 4), total, average, %, mention (failing in red), Khmer digits, Print</li></ul> |
| S4-T08 Excel score import | ✅ Done | <ul><li>**API-SCO-05b template** per class / test / subject: the students with their current score or X (the file round-trips), help in Khmer and English with max and decimals</li><li>**API-SCO-05 import** as job `SCORE_IMPORT`: same permission, assignment and lock checks as a save when it starts, lock checked again in the job (and the database trigger mapped to the same `PERIOD_LOCKED`); rows checked with the shared `ScoreService.check` (max, decimals) plus unknown / repeated / missing student ID and "not a number" (Khmer digits and "," accepted); **all or nothing** with the row error report; merged over the current sheet (empty rows and students not in the file keep their value) and written with the same audited `write` as a save (reason `IMPORT job N`); a retried job does not import twice</li><li>`ImportRows` (row errors, locale, own-upload check) moved to `kh.sms.jobs` and shared by the student, staff and score imports; `ExcelSheets.template` can pre-fill rows</li><li>**Screen**: "Import from Excel" on the sheet (editable sheets only) reuses the people `ImportPanel` (template, upload, progress, counts, error report); hidden behind a note while the screen has unsaved changes; the sheet reloads with the imported scores</li></ul> |

### Part C tests

| Test | What it proves |
|---|---|
| `scores.test.ts` (8) | Parsing (Khmer digits, comma, empty, letters, negative, max, decimals, trailing zeros), Khmer display, server row index, save retries with the same key and stops on a refusal |
| `score-sheet.test.tsx` (8) | Enter + absent + whole-sheet body, row problems on blur and on Save (focus to the first), server row errors on the right student, locked / not-assigned read-only, version conflict reload, Khmer digits typed and shown, load error |
| `score-class.test.tsx` (6), `score-classes.test.tsx` (4) | Tests by semester with the school's lock (`?schoolId=`), subject progress / complete, empty states, Khmer digits |
| `school-scores.test.tsx` (10), `ranking.test.tsx` (4), `scores-home.test.tsx` (2), pages (5) | Class completion, lock confirmation, unlock reason (client and server), calculation job summary / failure / refusal, request bodies per result type, ranking links per type, ties, 2 decimals, mention, Khmer digits |
| `ScoreImportIntegrationTest` (3) | Template lists the class with current scores and round-trips (Khmer digits accepted, X = absent, empty row keeps the value); six kinds of bad row import nothing and come back in the report on their rows; another teacher 403, another user's file 422 `fileId`, staff template `IMPORT_TEMPLATE_INVALID`, locked before start 409, locked while queued → job FAILED `PERIOD_LOCKED`; people imports unchanged after the `ImportRows` move |
| `score-import.test.tsx` (3) | Template of this sheet, upload + job body, counts, sheet reloaded with the imported scores; note instead of the panel while unsaved; not offered on a locked sheet |
| `ScoreApiIntegrationTest` (+school overview), `PostgresApiIntegrationTest` (+school overview) | Counts per class (leaver and late joiner not counted), class complete after the last subject, other school 404, unknown period 404 |
| **E2E 8** `e2e/scores.spec.ts` (Android) | Director imports 35 students into 7A of school 00003 (40 with the synthetic 5); teacher t001: Scores → 7A → semester 1 exam → maths; un-marks synthetic absences, types every score with one absent, Save; max error on its row; reload shows the scores in Khmer digits; the subject shows Complete. **Ran locally** on a private stack (backend 18080, frontend 13000, PostgreSQL 18 `sms_e2e4` with `--scores` synthetic data): passed, 75 scores (two runs' imports) entered and saved in 4.0 s |

### Part C results

| Check | Result |
|---|---|
| Backend `mvnw verify` (H2 + PostgreSQL 18) | 223 tests, 0 failures; 94.3 % lines (5148 / 5458) |
| Frontend `vitest` | 369 tests, 0 failures; 95.1 % lines / 87.7 % branches; `tsc` and ESLint clean |
| Flaky test to watch | One full run had `ImportIntegrationTest.templateMismatchAndAccessRules` fail: its job stayed `QUEUED` after `runPending()` (never claimed; no worker log line). It passed in the next full run and twice alone; cause not found yet. If CI shows it again: look at the shared H2 `jobs` table across test contexts (`JobQueueIntegrationTest` uses a 2030 clock) |
