# Sprint 5 Log — Report Books, Parents and Promotion

> **Sprint**: 5 (weeks 13–14) · **Plan**: [sprint-5-tasks.md](../design/sprint-5-tasks.md) (AGREED by PM 2026-12-09)
> **Tracking**: flow project *Daily Work* (1037205) — Sprint 5 Parts A–D
> **Status**: IN PROGRESS — Part A ✅ (ADR-009 approved 2026-12-09)

---

## PM decisions at the start (2026-12-09)

| Item | Decision |
|---|---|
| Sprint 4 gate | Approved at 91 |
| YEAR results when a semester has no tests (RA-4-06) | Refused until every semester has at least one locked test (`YEAR_NOT_READY`) — S5-T08 |
| Promotion suggestion | PROMOTED when the YEAR average is ≥ 50 % of the maximum (setting `promotion_pass_percent`); staff can change each student |
| Leaving the school level (end of grade 6, 9 or 12 in that school) | GRADUATED; the next school enrolls the student later, history stays linked |

## Part A — Data model, PDF decision, Sprint 4 follow-ups (2026-12-09)

| Task | Status | Evidence |
|---|---|---|
| S5-T01 Data model | ✅ Done | `V73` (H2 copy: tables only): <ul><li>`result_publications`: one row per class and result (PERIOD / SEMESTER / YEAR), published at / by, publish count; unique per class and result</li><li>`report_book_files`: one stored PDF per student and result; `files.purpose` gains `REPORT_BOOK`</li><li>`enrollments.year_result_by` / `year_result_at`; index `ix_enrollments_student`; setting `promotion_pass_percent` = 50</li><li>**family row-level security**: the app sets `app.family = 1` for parents and students (`ScopedJpaTransactionManager`); owner-rights lookups give the family's students, enrollments, classes and schools; **read-only** policies on students, enrollments, classes, schools, attendance records, results (**published only**), scores (**only when a result containing them is published** for the class), publications and report book files</li></ul>New `PostgresMigrationTest.familiesSeeOnlyTheirOwnChildrenAndOnlyPublishedResults` and `ScopeValuesTest.parentsAndStudentsGetTheFamilyFlag` |
| S5-T02 Sprint 4 follow-ups + synthetic parents | ✅ Done | <ul><li>**RA-4-05**: `DbTime` (now truncated to microseconds, what the database stores), used by the job queue and the audit log on H2</li><li>**RA-4-03**: on PostgreSQL the audit time comes from the database, read with `clock_timestamp()` in the same statement that takes the chain lock (no extra round trip): the chain order follows the lock order even when API pods clocks differ</li><li>**RA-4-01 / RA-4-02 / RA-4-05**: backend README checklist items 10–11 (index per new query, `EXPLAIN` on hot paths, `ON ONLY` + `CONCURRENTLY` + `ATTACH` after go-live, `DbTime`, family reads answer 404)</li><li>**Synthetic parents** `--parents`: one login per guardian (`syn.s00001.p0001`, role PARENT, linked); new testdata test (26 pass). Loaded twice into a migrated PostgreSQL 18 database: 230 parents, all linked, 70 with two children; a parent logs in. CI loads them and checks `parents=ok`</li></ul> |
| S5-T03 PDF spike + ADR-009 | ✅ Done (ADR-009 approved by PM 2026-12-09) | [ADR-009](../design/adr/ADR-009-pdf-khmer.md): the same report book page in (1) OpenHTMLtoPDF 1.2.4 and (2) headless Chromium, same Khmer OS fonts. (1) renders Khmer **wrong** (្ visible, no sub-consonants, ោ split); (2) is **correct**. Chromium as a command: one student 0.73 s, a **class of 45 in one PDF 0.89 s** (596 KB). Decision proposed: headless Chromium started by the worker, Khmer OS fonts in the worker image. Sample renders in `docs/design/adr/ADR-009/` |

### Found while building S5-T01

| Finding | Fix |
|---|---|
| **The first version opened the whole school to a parent.** Every staff rule asks `app_can_see_school_id(school)`, which checked "can this user read the school row?". The new family rule lets a parent read their child's school row, so the parent passed the staff check and saw every student, score and unpublished result of the school. Caught by the new PostgreSQL test before anything used it | `app_can_see_school_id` now uses the staff scope only (nationwide / school / district / province, as `schools_read`), never the family rule. The test checks the exact counts for a parent, a student, a session without the flag and a staff member |
| `id = any ((select f()))` is read by PostgreSQL as a set of rows, not one array | Written as `= any ((select f())::bigint[])`: one array, worked out once per query (not once per row) |

### Part A results

| Check | Result |
|---|---|
| Backend `mvnw verify` (H2 + PostgreSQL 18) | **230 tests, 0 failures**; 94.2 % lines (5310 / 5635) / 79.0 % branches (1790 / 2266) |
| Testdata `node --test` | 26 pass |
| Synthetic parents on PostgreSQL 18 | loaded twice: 230 parents, all linked; a parent logs in |

### Slip (RA-2-04)

A Node script that edited `people.mjs` wrote a real line break where the code needed the two characters `\n`. The testdata tests failed at once and the two lines were fixed with the Edit tool. RA-2-04 already says: multi-line code edits only with the Edit tool.

## Part B — Backend (started 2026-12-09)

| Task | Status | Notes |
|---|---|---|
| S5-T04 Publish + teacher comment | ✅ Done | <ul><li>**Publish** `POST /classes/{classId}/results/publish` (API-RES-04): director with `SCORE_APPROVE` of the school. Only a **current** result: every period it uses still locked (`PERIOD_NOT_LOCKED`), calculated, and no score sheet saved after the calculation (`RESULTS_NOT_CALCULATED`). Publishing again changes nothing. Audited</li><li>**Recalculating a published result** needs `confirmRepublish: true` (`RESULTS_ALREADY_PUBLISHED`, class and school-wide). The job then **withdraws** the publication (`withdrawn_at`, families see nothing), clears `published_at`, expires the report book PDFs (the retention job deletes them) and **keeps the teacher comments**. Publishing again counts up `publish_count`. The confirmation is audited with its reason</li><li>**Teacher comment** `PATCH /student-results/{resultId}/comment` (API-RES-07): homeroom teacher of the class only (`NOT_ASSIGNED_TO_CLASS`; other schools 404), up to 1000 characters, blank clears; refused once published (`COMMENT_LOCKED`, also checked in the update). Audited</li><li>Ranking list: each row has `resultId` and `teacherComment`; the list has `publishedAt`</li><li>`V74`: `result_publications.withdrawn_at`; the family rules skip withdrawn publications; `ix_student_results_id` (comment by result ID). V73 was already pushed, so the change is a new migration</li><li>Tests: 3 new H2 tests in `ResultApiIntegrationTest` (each rule), the PostgreSQL API test runs comment → publish → confirmed recalculation (worker scope) → publish again under row-level security, and `PostgresMigrationTest` checks that a withdrawn publication hides the scores from the parent</li></ul> |

S5-T04 check: backend `mvnw verify` (H2 + PostgreSQL 18) **233 tests, 0 failures**; 94.3 % lines (5444 / 5772) / 79.1 % branches (1830 / 2314).

| Task | Status | Notes |
|---|---|---|
| S5-T05 Report book data + cache | ✅ Done | <ul><li>`GET /students/{studentId}/results?academicYearId=` (API-RES-05): the student's results of the year (periods, semesters, year) with average, rank, mention</li><li>`GET /students/{studentId}/report-book?academicYearId=&resultType=&assessmentPeriodId=&semesterId=` (API-RES-06): school, class, homeroom teacher, student; one column per test of the result and one line per curriculum subject (score / absent / not entered, max, coefficient); total, average, percent, rank / class size, mention; absences and late days in the result's dates (a monthly test: its month; an exam or a semester: the semester; the year: the year); teacher comment</li><li>**Who sees what**: staff with `RESULT_VIEW` or `SCORE_APPROVE` of the school see every result; a linked parent (or the student's own login) only **published** ones: unpublished → `404 RESULT_NOT_PUBLISHED`, another family's child → `404 NOT_FOUND`, never 403. Checked in the service and by the database rules</li><li>**Cache**: a published book is kept in Redis for 7 days under the result's ID and publication time. A confirmed recalculation makes new result rows and a new publication, so a republished book never comes from the old entry (old entries expire). Unpublished books (staff only) are not cached</li><li>`V74` adds `app_homeroom_name(class)`: families cannot read staff rows (phone, ID …), so this owner-rights lookup gives only the name, and only for a class the caller sees. Without it a parent's book had no teacher name, and the shared cache entry would depend on who read it first (found by the PostgreSQL test). H2 uses a Java stand-in (`H2Functions`)</li><li>Tests: H2 `reportBookForStaffAndOnlyPublishedForTheFamily` (hand-checked figures, absences in and out of the dates, parent before / after publishing, other family, cache hit, new book after republishing); the PostgreSQL API test has a parent reading the book under the family rules and another parent getting 404</li><li>Moved to S5-T07 (parent endpoints, where the load is): `ETag` / `304` and `Cache-Control: private, no-cache` (today Spring Security sends `no-cache, no-store`). The results list (API-RES-05) is one indexed query and is not cached</li><li>The layout of the columns (all tests of a semester or the year) waits for the official report book sample (S5-T12)</li></ul> |

S5-T05 check: backend `mvnw verify` (H2 + PostgreSQL 18) **234 tests, 0 failures**; 94.4 % lines (5591 / 5922) / 79.2 % branches (1895 / 2393). The first full run failed once: the test's two subjects had the same curriculum order and random codes, so their order changed between runs (fixed in the test data: `sort_order` 1, 2).
