# Sprint 5 Log — Report Books, Parents and Promotion

> **Sprint**: 5 (weeks 13–14) · **Plan**: [sprint-5-tasks.md](../design/sprint-5-tasks.md) (AGREED by PM 2026-12-09)
> **Tracking**: flow project *Daily Work* (1037205) — Sprint 5 Parts A–D
> **Status**: READY FOR THE PM GATE — Parts A–C ✅, Part D ✅ except **S5-T12 (blocked, waiting for the PM)**; self-evaluation 90; T06–T13 committed (`aae53cf`, `f191461`), CI green. History: Part A ✅ (ADR-009 approved 2026-12-09, CI green on `c8aa864`); Part B T04–T05 CI green on `76627c0`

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

| Task | Status | Notes |
|---|---|---|
| S5-T06 Report book PDF | ✅ Done | <ul><li>**One student** `GET /students/{studentId}/report-book/pdf?…` (API-RES-09): published results only (staff and family alike; same access as the report book). The first request queues a job (`202`, `PENDING` + job; asking again while it runs gives the same job); the job renders, stores the file once (`report_book_files`, `files.purpose = REPORT_BOOK`) and later requests get a 15-minute download link (`200`, `READY`). The parent and the director download the **same stored file**: no second render. A confirmed recalculation removes it (S5-T04)</li><li>**Whole class** `POST /classes/{classId}/report-books/pdf` (API-RES-08): staff of the school only; one job, one PDF with a page per student in class-list order; also before publishing (to check and sign); the job's file is downloaded like other job files</li><li>**Rendering** (ADR-009): `ChromiumPdfRenderer` starts `chrome-headless-shell --print-to-pdf` per job, own temporary folder (page, profile, output) deleted afterwards, 60 s limit (killed after it, the job retries), at most 2 at once, no proxy / extensions / background networking. Not configured → `PDF_UNAVAILABLE` (503; the screen report book still works). Rendering runs outside transactions (RA-3-02)</li><li>**Template** `ReportBookHtml`: national header, school, title by result, student, one column per test, subject lines (score / អវត្តមាន / —), totals, rank, mention, absences, teacher comment, signatures; Khmer digits; every value escaped; no scripts; CSP `default-src 'none'`. The layout follows the S5-T03 sample until the official report book arrives (S5-T12)</li><li>**Sharing on PostgreSQL**: `V74` `files_report_book_read`: a `REPORT_BOOK` file can be read by whoever can read its `report_book_files` row (staff and family rules); all other files stay owner only. The download link is signed for the user and issued only after the report book access check</li><li>**Images and deploy**: Dockerfile targets `api` (default) and `worker` (+ Chrome for Testing 159.0.8154.6 pinned, `fonts-khmeros`); deploy builds `school-sms-worker`; Helm worker: own image, 2 GiB limit (Java 50 %), 512 MiB `/tmp`, `--no-sandbox` (ADR-009 follow-up: why)</li><li>**CI**: the backend job downloads the same Chromium version and `fonts-khmeros`, runs the real render test (fails if it is skipped) and keeps the class PDF as an artifact</li><li>Tests: H2 `studentPdfIsMadeOnceAndSharedByStaffAndFamily`, `classPdfIsOneJobForStaffOnly` (fake renderer in the test profile); PostgreSQL API test: parent's job stores the file, parent and director download it under row-level security, another parent 404; `ReportBookHtmlTest`: escaping (`<script>` in a comment), Khmer digits, a page per student, `PDF_UNAVAILABLE`, and the **real Chromium render of a class of 45: 1.1–1.5 s, 626 KB** on this PC (limit 60 s)</li></ul> |

### Slip (RA-2-04, again)

A Node script that appended the worker stage to the Dockerfile turned `\` + line break into nothing, so the `RUN` and `ENV` lines were joined. Seen at once and rewritten with the Edit tool. Same rule as before: multi-line edits only with the Edit tool — this time it was a file that is not Java (the rule applies to every file).

S5-T06 check: backend `mvnw verify` (H2 + PostgreSQL 18 + real Chromium) **239 tests, 0 failures, 0 skipped**; 94.1 % lines (5817 / 6180) / 78.9 % branches (1978 / 2508).

| Task | Status | Notes |
|---|---|---|
| S5-T07 Parent and student accounts and views | ✅ Done (backend; screens in Part C) | <ul><li>**Logins made by the school** (API-STU-10): `POST /guardians/{guardianId}/account` (PARENT) and `POST /students/{studentId}/account` (STUDENT), optional `username` (default `p{guardianId}` / the student code), `201` with a temporary password (`no-store`), must be changed at first login. Guardian: visible to the caller (other schools 404). Student: `STUDENT_EDIT` of the school, and only with an active class in **grades 10–12 of the current year** (AMB-004, `STUDENT_LOGIN_NOT_ALLOWED`). A second login → `ACCOUNT_EXISTS`; a used username → `USERNAME_TAKEN`. Audited</li><li>**Parent screens** (new module `kh.sms.family`): `GET /me/children` (API-PAR-01: children with their current class), `/me/children/{id}/summary` (API-PAR-02: class, this month's absences and late days, latest **published** result; announcements empty until Sprint 6; Redis 60 s per student), `/me/children/{id}/attendance?month=yyyy-MM` (API-PAR-03), `/me/children/{id}/report-book?…` (API-PAR-04: published only)</li><li>**Student home** `GET /me/student` (API-PAR-05): own summary and this year's published results; a student never reaches another child (404) or staff lists (403)</li><li>**A parent who is also staff** sees, on the parent screens, only what a parent sees (published only); the staff screens keep the staff rules</li><li>**Phones**: `Cache-Control: private, no-cache` + `ETag` on `/me/children/**` and `/me/student`; an unchanged answer is `304` (no body: mobile data)</li><li>Tests: H2 `StudentApiIntegrationTest.parentAndUpperSecondaryStudentLoginsWithATemporaryPassword` (grade 9 refused, grade 10 allowed, other school 404, first login must change password); `ResultApiIntegrationTest`: parents see only their own children and only published results (attendance months, bad month 422, ETag 304), parent who is also staff, student sees only themself; PostgreSQL API test: the parent screens and making a login under row-level security</li></ul> |

S5-T07 check: backend `mvnw verify` (H2 + PostgreSQL 18 + real Chromium) **243 tests, 0 failures, 0 skipped**; 94.3 % lines (6001 / 6364) / 79.0 % branches (2027 / 2565).

| Task | Status | Notes |
|---|---|---|
| S5-T08 Promotion + YEAR rule | ✅ Done (backend; screen in S5-T09) | <ul><li>**YEAR rule (RA-4-06)**: a YEAR calculation is refused until every semester of the year has at least one test (`YEAR_NOT_READY`, names the semesters, Khmer digits on Khmer screens); all of them must still be locked (`PERIOD_NOT_LOCKED`)</li><li>**Promotion** `POST /schools/{schoolId}/promotion?dryRun=true` (API-CLS-09, `CLASS_MANAGE` of the school; other schools 404): body = year, next year, and per class the next year's class for promoted students (next grade) and for repeaters (same grade) plus staff changes per student. The preview lists every student (ACTIVE, or already decided; transferred / dropped out are left out) with the YEAR average and percent, the **suggestion** (≥ `promotion_pass_percent` = 50 % → PROMOTED, or GRADUATED at the last grade of the school level — 6, 9, 12; below → REPEAT; no YEAR result → none) and the result used</li><li>**Confirm** (no `dryRun`): refused while a student has no result (`PROMOTION_INCOMPLETE`, staff may choose one) or a needed target class is missing (`REQUIRED`); target classes must be of this school, the next year and the right grade; GRADUATED only at a last grade, PROMOTED never at grade 12. Then a **job** (one transaction per class): the old enrollment keeps its row and becomes COMPLETED with `year_result`, who and when; a new ACTIVE enrollment in the next year's class from the next year's first day (`is_repeater` for repeaters); graduates get none. One audit entry per class. A student already decided is never changed again: running it twice changes nothing (`alreadyDone`)</li><li>**Years (BR-006)**: the next year must exist and start after this one ends (`NEXT_YEAR_MISSING`); only the year that is ending can be promoted — the current year, or the year just before it once the next year is current (`YEAR_CLOSED` otherwise)</li><li>Tests: H2 `PromotionApiIntegrationTest` (preview = YEAR result, staff change, incomplete, each plan check, permissions; job: old rows kept, next-year rows, repeaters, graduation, audit, second run changes nothing; years), `ResultApiIntegrationTest.yearResultsWaitForATestInEverySemester`; PostgreSQL: preview and job under row-level security with year partitions</li></ul> |

**For the PM (S5-T08)**: the request names the next year's class for each class (promoted → one class of the next grade, repeaters → one class of the same grade). Splitting one class into several next-year classes is done afterwards with "move to another class" (API-CLS-08). Say if the school wants to choose the class per student at promotion time instead.

S5-T08 check: backend `mvnw verify` (H2 + PostgreSQL 18 + real Chromium) **248 tests, 0 failures, 0 skipped**; 94.4 % lines (6188 / 6556) / 79.5 % branches (2126 / 2675).

## Part C — Screens (started 2026-12-09)

| Task | Status | Notes |
|---|---|---|
| S5-T09 Staff screens | ✅ Done | <ul><li>**Director's scores screen** (`/scores`): new "Publish results" card — after a confirmation it publishes the chosen result (test / semester / year) for every class, one request per class, then shows "Published: n of m classes" and **the list of classes not published with the server's reason** (not calculated, scores changed since, test unlocked …). "Calculate" on a published result now asks first (**republish confirmation**: families lose the results until published again, comments kept, old PDFs deleted) and sends `confirmRepublish`</li><li>**Ranking list** (`/scores/classes/{id}/ranking`): publication badge ("Published dd/mm/yyyy" / "Not published yet"); "Publish" for the class (director, confirmation); **teacher comment** column — the homeroom teacher edits each student's comment in a dialog (1000 characters, counter, server field errors) until publishing; the list is updated in place; a "Report book" link per student; **"Report books (PDF)"** for the whole class as a job (progress, then "Download report books"). A teacher's way back goes to their class; the homeroom teacher reaches the list from the test ("Ranking and comments")</li><li>**Report book view** (`/scores/students/{id}/report-book?year=&type=&period=|semester=&class=`): school, class, student, birth date, homeroom teacher, publication; one column per test, score / អវត្តមាន / — per subject (not-counted subjects greyed), max, coefficient, total; average, rank / size, percent, mention (fail in red), absences in the result's dates, comment. **"PDF"** only once published: downloads at once when stored, otherwise waits for the job and then downloads</li><li>**Promotion** (`/classes/promotion`, menu "Promotion" for `CLASS_MANAGE`; replaces the "Report books — Sprint 5" placeholder, report books are reached from Scores): next year (only years after the current one; message when none), per class the next year's class for promoted students and for repeaters — **guessed** (7A → 8A, same letter, else the first class of the grade) and changeable, classes can be left out; **Preview** shows each student's year % and suggested result, staff change any result (the preview is asked again with the changes), students without a result are counted and block "Promote"; GRADUATED only offered at grades 6 / 9 / 12, PROMOTED not at 12; confirm → job progress → "Done: n promoted, n repeat, n graduated (n already done)"</li><li>Khmer and English for every new text; Khmer digits through `formatNumber`</li><li>Tests (Vitest): ranking (publish with confirmation and body, published state hides editing, homeroom comment saved in place, class PDF job → download, links), report book (marks / absent / not entered, figures, Khmer digits, PDF after publishing only, stored PDF at once, PDF after the job, error), promotion (guessed targets, preview body, missing result, change → new preview, confirm → job summary, no next year, Khmer), director screen (republish confirmation, publish all with the not-published list), class page (homeroom link only for the homeroom teacher); menu tests moved from the removed placeholder to "Announcements — Sprint 6"</li></ul> |

S5-T09 check: frontend `tsc` (with Next route types) and ESLint clean; Vitest **387 tests, 0 failures** (84 files); 94.6 % lines / 86.8 % branches. Not yet clicked through in a browser against the new backend (the running dev backend is the earlier build); the Sprint 5 E2E (S5-T13) covers publish → parent.

| Task | Status | Notes |
|---|---|---|
| S5-T10 Parent and student home | ✅ Done (phone check on Android in S5-T13) | <ul><li>**Menu**: "My children" (parents) → `/my-children`, "My results" (students) → `/my-results` — no longer "coming soon"</li><li>**Parent home**: with more than one child, large buttons switch child (`?child=`, so the back button and links keep it); with one, the child's name as the title; no linked child → "ask the school"</li><li>**One child** (same screen for the student, from `/me/student`): class and school; **this month** as three large tiles (absent without permission — red when > 0, with permission, late — amber); **latest published result** (test / semester / whole year, average, rank "2 of 40", mention, fail in red) with a full-width "Open the report book" button; **attendance by month** with large ‹ › buttons, the days absent or late with the teacher's note, or "Present every school day"; **report books** of the year as large rows (name, average, rank) → report book</li><li>**Report book** `/family/{id}/report-book?…`: the same view as staff but through the family endpoint (published only, also for a parent who is staff; no publication badge), a large "Back" to the child, and the PDF (stored once, or made by a job then downloaded)</li><li>Backend: `GET /me/children/{id}/results?academicYearId=` (the report book list; default the year of the child's class; family check, other families 404) — tests added to the H2 family test</li><li>Simple words, Khmer and English (new `family` message file), Khmer digits (numbers, dates, the month name), touch targets ≥ 48 px</li><li>Tests (Vitest): parent home (first child, tabs, address `?child=`, counts, latest, report book links, attendance list and month change, nothing published, no child, Khmer, server error), student home, month arithmetic across years, family report book (family endpoint, back link, PDF); home-page and menu tests updated (family links now live)</li></ul> |

S5-T10 check: frontend `tsc` + ESLint clean, Vitest **397 tests, 0 failures**, 94.2 % lines / 86.4 % branches; backend `mvnw verify` **248 tests, 0 failures, 0 skipped**, 94.4 % / 79.5 %. Not yet tried on a phone against a running backend (S5-T13).

## Part D — Load and QA (started 2026-12-09)

| Task | Status | Notes |
|---|---|---|
| S5-T11 Load: results day + PDF jobs | ✅ Done | `src/infra/load/results-day.js` (k6) + README section + CI smoke (last in the `e2e` job: 30 parents of 10 schools at 5/s). setup() acts as each director (lock the first test, calculate the school, publish every class; a second run is harmless) and can time class PDFs (`PDF_CLASSES`). Each virtual user is a parent on their own phone: children → summary → report book list → report book, sending the last ETag like a browser. Thresholds: report book p95/p99 ≤ 50/150 ms (NFR-PERF-01, cached), other reads ≤ 200/500 ms, errors < 0.1 %, no failed login, ≥ 1 book read, setup must publish ≥ 1 class (a run that did no work fails). **One fix in the synthetic data found by it** (below) |
| S5-T12 Known answers + report book layout | ⏸ Prepared — waiting for the PM's documents | Needs one official filled score sheet (anonymized) with EXT-001 / EXT-002, and an official report book. **Ready for them (2026-12-09)**: <ul><li>`OfficialSheetTest` + `OfficialSheetComparison`: every folder under `src/test/resources/official-sheets/` (sheet, subjects = EXT-001, mention bands = EXT-002, rules) is run through the same calculator as the result job; total, average, percent, rank and mention are compared per student (Khmer digits and 45 / 45.00 read as equal) and a report `target/official-sheets/<case>.md` lists every difference. A case passes when each difference has a PM decision in `decisions.csv`. Without a case the test is skipped with "waiting for the PM". A made-up example with two deliberate differences proves it (one open, one decided), and an incomplete sheet is reported, not guessed. Format and anonymizing rules: `official-sheets/README.md`</li><li>[Report book layout checklist](../qa/report-book-layout-checklist.md): 40 items in 6 groups, with what our PDF shows today, to fill in against the official book</li><li>[What to send](../qa/S5-T12-what-to-send.md): a short request for the school (one class, one test, the subject and mention tables, one report book; names covered)</li></ul> |

### S5-T11 setup

This PC (Windows 11; PostgreSQL 18, Redis, backend and k6 on the same machine), database `sms_load` (the Sprint 4 data: 100 synthetic schools, 1,002 classes, 30,000 students, 360,000 scores) plus **22,500 parent logins** (one per synthetic guardian, made like `--parents`), migrated to V74. One backend (`api,local`: API + job worker, worker concurrency 8, `app.pdf.max-concurrent` 2, real headless Chromium + Khmer OS fonts). 1,000 parents (100 schools × 10).

**Target.** Results days are spread: schools publish a test over about two weeks. Assume 1,000 schools publish on the same afternoon (≈ 600,000 parents) and 30 % open the app in the first hour: ≈ 50 home screens/s, ≈ 150/s at a 3× peak. Each home screen is 4 requests.

### S5-T11 results — parents on results day

| Run | children / summary / results p95 (≤ 200) | report book p95 / p99 (≤ 50 / 150) | Books read | Errors |
|---|---|---|---|---|
| 50/s after a 60 s ramp, 2 min | 6.9 / 8.6 / 7.5 ms | **12.0 / 15.6 ms** | 7,392 (37.9/s) | **0 %**, 0 failed logins |
| **150/s after a 60 s ramp, 2 min** | 6.5 / 7.4 / 8.4 ms | **6.9 / 10.3 ms** | 22,525 (115.2/s) | **0 %**, 0 failed logins, 0 dropped |

The published book comes from Redis (S5-T05) and the summary is cached a minute; three answers in four were `304 Not Modified` (ETag, S5-T07), so phones download almost nothing on a second look. At 3× the estimated peak every read stays below 12 ms (p95): the parents' side has a large margin. The 136 "no book" in the first run were the parents of the 18 classes refused by the fix below (0 after it).

### S5-T11 results — report book PDFs (NFR-PERF-05)

100 class PDFs (≈ 25–30 students each, one PDF per class) queued during setup, times from the `jobs` table: **first queued → last finished 65 s** (while the 100 calculations were also running), **4.7 s per job on average** (max 5.9 s), 523 KB per file; a smaller run: 12 classes in 7 s. That is **≈ 95–100 class PDFs per minute on one worker** with 2 renders at a time; queueing answers 202 at once.

**Extrapolation.** If every class of 10,000 schools (≈ 200,000 classes of up to 45 students, ×1.5 the work) printed its report books for the same test: ≈ 200,000 ÷ 65/min ≈ **51 hours of one worker** — spread over the two weeks of results this is fine, and each worker pod added divides it (4 pods ≈ 13 h). Parents' single-student PDFs are made once and shared (S5-T06). Of the 4.7 s per job, the render of a 45-student page is 1.1–1.5 s (S5-T06), so most of the time is reading each student's book one by one; batching that read is the first lever if PDF queues grow (noted for later, **RA-5-01**). Helm: the worker can be scaled on queue depth without code changes.

### Found by S5-T11

| Finding | Fix |
|---|---|
| The synthetic score sheets were dated on their test's day (`entered_at` = e.g. 2026-12-20 10:00), which can be **in the future**. Publishing checks that no sheet was saved after the calculation, so it refused those classes (`RESULTS_NOT_CALCULATED`, 18 classes here). In CI, where every sheet is new, **every** publish would have failed — the new smoke and E2E 10 would have failed | `scores.mjs`: `least(test day 10:00, now())` (26 generator tests pass). The two local databases were repaired with one update (dates in the future → yesterday) |
| The first full run hung in setup: it logged in again for every PDF job, and polling a job after the 5th quick login of the same director no longer answered 200, so the poll loop waited its full limit | `results-day.js`: one login per director for all its jobs, and a 4xx while polling a job stops the wait with a message instead of retrying |

S5-T11 check: the smoke configuration (`SCHOOLS=2 PARENTS=5 RATE=5`) and both full runs pass; JSON summaries kept with the run (`results-50.json`, `results-150.json`).

| Task | Status | Notes |
|---|---|---|
| S5-T13 Sprint 5 QA | ✅ Done (CI run pending until pushed) | E2E 10 and 11 (below), independent code review and security review of the parent access (findings fixed), one bug found by E2E 11 (Redis evictions), coverage, 7-dimension self-evaluation and retro ([SPRINT-5-RETRO.md](SPRINT-5-RETRO.md)) |

### S5-T13 — E2E 10 and 11 (Android emulation)

| E2E | Flow | Result (private local stack: backend 18080, frontend 13000, PostgreSQL 18 `sms_e2e4` with `--scores --parents`, real Chromium) |
|---|---|---|
| **E2E 10** `e2e/parents.spec.ts` | Director of school 00006: December test → lock → calculate (on a second run: confirms recalculating the published results) → "Publish" for every class (6 / 6). Parent `p0001` on the phone: My children → latest result with Khmer digits ("… ក្នុងចំណោម …") → Open the report book → total in Khmer digits, no publication time → **PDF**: made by a job, downloaded, starts with `%PDF-`. Another family's children (from `p0002`): 404 on summary and results, and `?child=` with a stranger's ID shows the parent's own child | **passes**, also when run again |
| **E2E 11** `e2e/promotion.spec.ts` | Next school year (made by the super admin if missing — the setup now keeps the admin's new password in the E2E state), director of primary school 00007 creates next year's 1A and 2A. Promotion: only 1A and 6A, targets guessed (1A → 2A, repeaters → 1A); no year results in the synthetic year, so every result is chosen (1A: one repeats, the rest go up; 6A graduates) → Promote → job → "4 promoted, 1 repeat, 5 graduated"; next year's 2A and 1A have students; this year's rows shown as done | **passes**; a second run: everything "already done", nothing changed |
| E2E 9 (Sprint 4) | Now through the new ranking screen | passes |

CI: the `e2e` job now installs the same pinned headless Chromium + Khmer OS fonts before starting the backend, so E2E 10 downloads a real PDF there too.

### Found by S5-T13

| Finding | Fix |
|---|---|
| **E2E 11: next year's class list still showed 0 students after the promotion.** Spring Data Redis 4 evicts cache entries asynchronously with `UNLINK` and does not wait. On this PC's Redis 3.0 `UNLINK` does not exist and every eviction failed silently (class lists, academic years, curriculum … stayed stale for their TTL); on Redis 8 the eviction could still land after the next read. The H2 tests use an in-memory cache, so nothing caught it | `CacheConfig`: `RedisCacheWriter.create(…, immediateWrites())` — evict / clear are a `DEL` that has finished when the call returns. New `RedisCacheEvictionTest` against a real Redis (runs when `SMS_TEST_REDIS_HOST` is set; fails without the fix on Redis 3.0, passes with it); the backend CI job gets a Redis 8 service and fails if the test was skipped |
| The scratch frontend copy used for local E2E lost files in `node_modules` after an interrupted build | Reinstalled from the local store (local only) |

### Independent code review (code-reviewer) — verdict REJECT → fixed

| # | Finding | Action |
|---|---|---|
| H1 | A PDF job could link a file with the **old marks** while a confirmed recalculation was running (its "still current?" check did not wait for the recalculation), and the link would survive | **Fixed**: the recalculation locks the result's rows first (`for update`); the job locks its row before linking. Either the job finishes before the recalculation removes the links, or it waits and finds its result gone |
| H2 | After promotion the family screens took next year's ACTIVE enrollment: parents saw "no results" right when year results are published | **Fixed**: the placement is the enrollment of the **current** year (active first), else the active one, else the latest. Test in `PromotionApiIntegrationTest`. A year switch on the family screen is a Sprint 6 item (RA-5-05) |
| M1 | V74 edited after it was pushed (Flyway checksum) | **Fixed**: V74 back to its pushed content; the policy is in **V75** (with H2 copy). New CI step: committed migrations must be unchanged (RA-5-02) |
| M2 | PDF bytes written to storage inside the transaction; two jobs for the same book could fail on the unique key | **Fixed**: `FileService` stores first, then records in a short transaction of its own (removes the object if recording fails); the class PDF too; the link insert has `on conflict do nothing` |
| M3 | Two staff creating the same family login at once could leave a second working account | **Fixed**: the link is set only `where user_id is null`; otherwise `ACCOUNT_EXISTS` and the new user rolls back |
| M4 | The promotion screen could not promote the year just ended once next year was current (the server allows it) | **Fixed**: a "school year that ends" choice (current or the year just before it); component test |
| L1 | A finished job whose file was not linked was answered as PENDING again and again | **Fixed**: the pending job is reused only while QUEUED / RUNNING |
| L2 | "Publish" for a school is one request per class from the browser | Accepted for the pilot (one school publishes ≤ 30 classes; the summary lists what was not published); a server-side job later if needed |
| L3 | Child switcher used tab roles without tab behaviour | **Fixed**: a group of buttons with `aria-pressed` |
| L4 | Student home read its summary twice | **Fixed**: the `/me/student` answer seeds the summary |
| L5 | The screen lists the last grades (6 / 9 / 12) itself | Accepted: the server checks them again (`education_levels`), the screen only hides options |

### Security review of the parent access (security-auditor) — approve with conditions, nothing ≥ CVSS 7.0

Confirmed in the code: /me paths always use the family view (also for staff who are parents), "not yours" is 404 before any publication check, the report book cache is checked after access, the ETag answers are `private`, PDF links are signed per user and re-checked under RLS, temporary passwords are random, `no-store`, forced to change and never audited.

| # | Finding (CVSS) | Action |
|---|---|---|
| F1 | A clerk of school A could create (and take over) the login of a guardian whose other child is at school B (4.1) | **Fixed**: the caller must manage the students of every school the guardian's children attend (404 otherwise); test |
| F2 | The family summary (60 s cache) was not dropped when a result was withdrawn (3.1) | **Fixed**: dropped for the class's students after the withdrawal commits; test (no cache clearing in the test) |
| F3 | V74 edited after push | Fixed with M1 |
| F4 | Owner-rights functions: `search_path = public` without `pg_temp` (hardening) | **Fixed** in V75 (`public, pg_temp`) |
| — | Temporary passwords of new parent / student logins do not expire | Recorded (RA-5-06) |

### Part D results

| Check | Result |
|---|---|
| Backend `mvnw verify` (H2 + PostgreSQL 18 + Redis + real Chromium) | **250 tests, 0 failures, 0 skipped**; 94.5 % lines (6228 / 6593) / 79.6 % branches (2141 / 2691) |
| Frontend | `tsc` (+ route types) and ESLint clean; Vitest **398 tests, 0 failures** (85 files), 94.2 % lines / 86.4 % branches |
| E2E 9, 10, 11 (Android, private local stack, frontend and backend rebuilt after the review fixes) | all pass, also when run again |
| k6 results day | 150/s after a ramp: report book p95 6.9 ms, other reads ≤ 8.4 ms, 0 errors |
| PDF jobs | ≈ 95–100 class PDFs / min / worker; 10,000 schools × all classes ≈ 51 worker-hours, spread over the two results weeks |

**CI (first run with the real renderer, `aae53cf`)**: everything green except the real Chromium test: Ubuntu 24.04 blocks unprivileged user namespaces with AppArmor, so Chromium's sandbox could not start (exit 133). The backend and e2e jobs now allow them on the throw-away runner (`kernel.apparmor_restrict_unprivileged_userns=0`), so CI renders **with** the sandbox. The same restriction exists on Ubuntu 23.10+ nodes: input for the PM's `--no-sandbox` decision for the worker pod (ADR-009).
**CI green on `f191461`** (run 48241484908): migrations, testdata, backend (H2 + PostgreSQL + Redis 8 + real Chromium with the sandbox, migration check), frontend, helm, e2e (E2E 1–11 on desktop and Android, attendance + score + results-day load smokes).
