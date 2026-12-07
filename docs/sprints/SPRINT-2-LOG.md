# Sprint 2 Log — People, Classes, Jobs

> **Sprint**: 2 (weeks 7–8) · **Plan**: [sprint-2-tasks.md](../design/sprint-2-tasks.md) (AGREED by PM 2026-12-03)
> **Tracking**: flow project *Daily Work* (1037205) — Part A–D tasks
> **Status**: ✅ CLOSED — gate approved by PM 2026-12-07 at score 88 (carry-overs: RA-1-03 first CI run, RA-2-01 PostgreSQL API tests)

---

## Part A — Data model, jobs and files (2026-12-03)

| Task | Status | Evidence |
|---|---|---|
| S2-T01 Migrations | ✅ Done | `V62` calendar + curriculum (+ `grades.has_tracks` for grades 10–12, `system_settings` with the student-code pattern), `V63` staff / students / guardians (class S fields as one encrypted column), `V64` classes / enrollments / teaching assignments, `V65` jobs / files, `V66` row-level security for all school-owned tables, jobs and files. H2 copies of V62–V65. **Applied on local PostgreSQL 18** (all 5, app healthy). New PostgreSQL tests (constraints + RLS) run in CI on `sms_test` |
| S2-T02 Jobs | ✅ Done | PostgreSQL queue (`FOR UPDATE SKIP LOCKED`), `JobWorker` on virtual threads (worker process only), progress + heartbeat, back-off retries, `JobFailure` for business failures, dead-worker recovery, `GET /api/v1/jobs/{id}` (owner only, error in the reader's language). ADR-007 amendment A1. 8 tests |
| S2-T03 Files | ✅ Done | `FileStore` (local folder / S3 for SeaweedFS), `.xlsx` upload checks (real content, no macros, zip-bomb and path guards, 10 MB), 15-minute signed links bound to the user, streaming download, `FILE_*` catalog codes. ADR-002 amendment A1. 9 tests |
| S2-T04 Retro actions | ✅ Done | RA-1-01: `.github/scripts/check-migrations.sh` + CI job `migrations` (tested on a simulated repo: V6 below V60 fails, duplicates fail, orphan H2 copies fail). RA-1-04: `migrate` profile + Helm pre-install / pre-upgrade Job; api / worker pods run with Flyway off and no owner password (**real run: migrate profile exits 0**). ADR-008 #8 updated |

### Verification

| Check | Result |
|---|---|
| Backend `mvnw verify` (JDK 25, H2) | **133 run · 0 failures · 9 skipped** (PostgreSQL tests → CI) |
| Coverage | **91.2 % lines, 74.2 % branches** (gates 80 / 70) |
| Local PostgreSQL 18 | V62–V66 applied; health UP; `migrate` profile: "up to date", exit 0 |
| Migration check script | All rules verified on a throw-away git repo |

### Problem found and fixed — CSRF (security, from Sprint 1)

While testing uploads, a logged-in request **without** the CSRF token was accepted. Cause: Spring Security's resource-server support silently skips CSRF for every request whose token the bearer resolver finds, and our resolver also reads the session cookie — so CSRF protected nothing for logged-in browsers (the Sprint 1 test only covered a request without a session). Risk was limited by the `SameSite` session cookie, but ADR-006 #5 was not met.
**Fix:** `SecurityConfig` registers the `CsrfFilter` itself — every unsafe method needs the token except real `Authorization: Bearer` clients and the Telegram webhook. Regression test `loggedInCookieRequestsWithoutCsrfTokenAreRejected`. Reported on flow (S2-T03).

### Decisions and deviations in Part A

| Item | Decision | Reason |
|---|---|---|
| `students.school_id` (current school) | Added (not in DB design §4.5) | Row-level security and school lists without a join; a student not yet in a class still belongs to a school |
| `staff` / `guardians.registered_school_id` | Added | Row-level security: `INSERT … RETURNING` must pass the read policy before the first assignment / link exists |
| `enrollments` / `teaching_assignments.school_id` | Copied from the class, kept equal by a composite FK | Fast per-school queries and RLS at 10,000 schools |
| `assessment_periods.month` → `period_month`, setting `value` → `setting_value` | Renamed | `MONTH` and `VALUE` are reserved words in H2 |
| One-per-semester exam, curriculum rule with no track | `UNIQUE NULLS NOT DISTINCT` (PostgreSQL 15+, H2 2.x) | Plain unique constraints let duplicates through when a column is empty |
| Partial / trigram indexes | PostgreSQL only; services check the same rules on H2 | H2 has neither |
| Server-side encryption header on S3 | Not sent | SeaweedFS support uncertain; volumes are encrypted (ADR-004 #4) |
| Jobs run with system scope | Yes; the request that queues a job checks permission + school scope, handlers stay in `job.school_id` | No user session in the worker |
| Virus scan of uploads | **Open** — ClamAV in the data center | Structural checks already stop macros, zip bombs, path tricks |

---

## Part B — Calendar, curriculum and staff APIs (2026-12-04)

| Task | Status | Evidence |
|---|---|---|
| S2-T05 Academic calendar | ✅ Done | `kh.sms.academic` — API-CAL-01..05: years (no overlapping dates, unique name), `set-current` keeps **exactly one** current year (same transaction + partial unique index), semesters 1 / 2 inside the year without overlap, monthly tests (one per month) and one semester exam per semester. Cached 24 h, cleared on change. `currentYearId()` → `NO_CURRENT_YEAR` for later modules |
| S2-T06 Curriculum | ✅ Done | API-CUR-01..06: subjects (upper-case unique code, never deleted — made inactive), curriculum per year / grade / track with max score, coefficient, report order; grades 10–12 **require** a track, others refuse one (EXT-003 data rule); copy to another year (re-runnable, skips existing rows; mention bands copied per level when the target has none); mention bands checked by `MENTION_BANDS_INVALID`. All cached 24 h |
| S2-T07 Staff | ✅ Done | `kh.sms.people` — API-STF-01..06: staff records, first assignment on create, optional login (school role via the user service, temporary password shown once), keyset list with position / name / code search, edit with `version`, assign by ID or by staff code (transfer in), end assignment with history kept |

### Verification

| Check | Result |
|---|---|
| Backend `mvnw verify` (JDK 25, H2) | **142 run · 0 failures · 9 skipped** (PostgreSQL tests → CI) |
| Coverage | **92.7 % lines, 76.5 % branches** (gates 80 / 70) |
| New tests | `CalendarCurriculumIntegrationTest` (5), `StaffApiIntegrationTest` (4) — one current year, overlaps, duplicates, track rule, copy, every band error, 404 across schools, transfer with history and role removal |

### Decisions and deviations in Part B

| Item | Decision | Reason |
|---|---|---|
| Who changes the calendar / curriculum | Only **nationwide** roles (`AccessGuard.requireNationwide`) | V51 also gives directors `CALENDAR_MANAGE`, but the calendar is national data; school roles read only |
| Mention band boundaries | A band runs from its minimum (inclusive) to the next band's minimum; the top band includes 100. Valid = starts at 0, each `max` equals the next `min`, ends at 100 | BR-037 does not say how boundaries meet; this form has no gaps at 2-decimal averages (e.g. 49.995) |
| Lock / unlock periods (API-CAL-06/07) | Not in Part B | Per-school lock (AMB-002) belongs with scores (Sprint 3) |
| `CURRICULUM_IN_USE` | Code and messages added; check activates when the `scores` table exists | Nothing references curriculum rows yet |
| Staff transfer lookup | By staff code across schools through `SystemReads` (new short read-only transaction with system scope); returns only the internal ID | Row-level security hides other schools' staff; `SystemScope` alone does nothing inside an open transaction (scope is set at transaction start) |
| Ending an assignment | Also deletes the person's login roles at that school and bumps their permission version | A transferred teacher must lose access to the old school at once (NFR-SEC-ACCESS) |
| Staff history in PostgreSQL | A school sees only the history rows at schools in its scope; nationwide roles see all | Same rule as RLS on `school_staff` (V66) |
| Staff import (API-STF-07) | Moved to T09 (Excel import) | Uses the same import job as students |

New catalog codes (EN / KM / default): `STAFF_ALREADY_ASSIGNED`, `SCHOOL_INACTIVE`, `NO_CURRENT_YEAR`, `INVALID_DATE_RANGE`, `ACADEMIC_YEAR_OVERLAP`, `MENTION_BANDS_INVALID`, `CURRICULUM_IN_USE`.

---

## Part C — Students, import and classes APIs (2026-12-04)

| Task | Status | Evidence |
|---|---|---|
| S2-T08 Students + guardians | ✅ Done | API-STU-01, 03..09. One lifelong record; no official ID → temporary `TMP-` code (8 characters, no look-alikes); official code checked against the `student_code_pattern` setting, never `TMP-`, unique; every code change kept in `student_code_changes`. Same Khmer name + date of birth → `POSSIBLE_DUPLICATE_STUDENT` unless `confirmDuplicate`. Class S fields **encrypted** (AES-256-GCM, bound to the row) and only with `STUDENT_SENSITIVE_VIEW`; reads audited (`READ_SENSITIVE`). Guardians shared by siblings, one main contact (`PRIMARY_GUARDIAN_EXISTS`), `GUARDIAN_ALREADY_LINKED`. Search by Khmer / Latin name or code; temporary-ID list (`temporaryOnly=true`) |
| S2-T09 Excel import | ✅ Done | API-STU-12/13 and API-STF-07. Bilingual templates (help sheet), upload → job → progress; every row checked first; **one bad row → nothing imported** + error report file (user's rows + errors in the user's language, owner-only download); all rows written in one transaction; siblings in a file share one guardian; optional class in the current year. Khmer digits and `ប្រុស/ស្រី`, `ឪពុក/ម្តាយ…` accepted. **300-student file imports** (test) |
| S2-T10 Classes | ✅ Done | API-CLS-01..08, 10..12. Classes per school and year (grade must be taught by the school, track rule, unique name `CLASS_NAME_TAKEN`, homeroom must work at the school `TEACHER_NOT_IN_SCHOOL`); class list cached 1 h, cleared per school / year after commit; enroll many all-or-nothing with `ALREADY_ENROLLED`; move within school / year / grade (`GRADE_MISMATCH`); drop out needs date + reason (`LEAVE_REASON_REQUIRED`), `ENROLLMENT_NOT_ACTIVE`; teachers per subject from the class's curriculum; **teacher home** `/me/teaching` (homeroom first) |

### Verification

| Check | Result |
|---|---|
| Backend `mvnw verify` (JDK 25, H2) | **155 run · 0 failures · 9 skipped** (PostgreSQL tests → CI) |
| Coverage | **93.6 % lines, 76.7 % branches** (gates 80 / 70) |
| New tests | `StudentApiIntegrationTest` (3), `ClassApiIntegrationTest` (3), `ImportIntegrationTest` (4, incl. 300 students ≈ 6 s), `ColumnCryptoTest` (3) |
| Local PostgreSQL 18 + Redis | App started with `api,local`: health UP, local column key created in `~/.sms/column-key`, unauthenticated API call → 401 |

### Decisions and deviations in Part C

| Item | Decision | Reason |
|---|---|---|
| Column-encryption key | New `ColumnCrypto`; servers need `APP_CRYPTO_KEYS` (Helm required secret added); developer PC / tests generate one key file outside the repo; migrate Job runs without keys | ADR-004 §2.3 (implementation note added to ADR-004) |
| Duplicate warning scope | Within the caller's visible students (API) / the job's school (import) | Searching all schools would reveal other schools' student codes; cross-school lookup comes with transfers (Sprint 7, API-STU-02) |
| Student list | By the student's **current school** (`students.school_id`), with the current class when enrolled | Newly registered students without a class must still be found (Part A deviation) |
| Moving class | Update the enrollment's class in place; old / new class in the audit log | Same year and grade; the enrollment keeps its dates and repeater flag |
| `TRANSFERRED_OUT` | Not settable through API-CLS-07 | Belongs to the transfer flow (Sprint 7) |
| Import and class S fields | Not imported | Need their own permission; entered on the student form |
| Import duplicate rows | A row matching an existing student or another row (same name + date of birth) is an error unless `confirmDuplicates` | Same rule as the form (BR-003) |
| Promotion (API-CLS-09), student lookup (API-STU-02), parent login (API-STU-10), history (API-STU-11) | Not in Part C | Planned in later sprints (sprint-2-tasks scope: STU-01, 03..09) |
| Job progress while writing | Written inside the import transaction, so it shows when the job ends | Acceptable for ≤ 2000 rows; revisit if imports get slow |

New catalog codes (EN / KM / default): `POSSIBLE_DUPLICATE_STUDENT`, `PRIMARY_GUARDIAN_EXISTS`, `GUARDIAN_ALREADY_LINKED`, `CLASS_NAME_TAKEN`, `ALREADY_ENROLLED`, `ENROLLMENT_NOT_ACTIVE`, `GRADE_MISMATCH`, `LEAVE_REASON_REQUIRED`, `TEACHER_NOT_IN_SCHOOL`; field labels for import columns.

---

## Part D — Screens, synthetic data and QA (2026-12-04)

| Task | Status | Evidence |
|---|---|---|
| Shared groundwork | ✅ Done | Message files per area (`messages/{km,en}/{academic,people,classes}.json`, merged in `messages/index.ts`, key-parity test); `api()` multipart upload (CSRF header included); Sprint 2 types; hooks `use-academic`, `use-jobs` (upload, signed download, job polling); `school-choice` (own school or `?school=` for nationwide users); menu: Students, Classes, Staff, **My classes** (teachers), **Academic setup**; Suspense boundary in the app layout |
| S2-T11 Setup screens | ✅ Done | `/settings/academic`: years (set current), calendar (semesters, monthly tests / exams), subjects, curriculum per grade / track (track only for 10–12, copy to another year), mention bands with the live 0–100 check. Read-only for school roles |
| S2-T12 Staff + students | ✅ Done | `/staff` (+ new, detail with history and end assignment, add from another school by code, import), `/students` (+ new with duplicate dialog, detail with ID history, protected section only when allowed, guardians panel, import). One `ImportPanel`: template, upload, progress, counts or error report |
| S2-T13 Classes + teacher home | ✅ Done | `/classes` (by grade, create), `/classes/[id]` (students: enroll, move, drop out, repeater; teachers per subject; read-only for teachers), `/teaching` phone-first teacher home |
| S2-T14 Synthetic data | ✅ Done | Generator adds year, staff records, classes, students, guardians (siblings share), enrollments; streamed school by school (`--schools 10000 --students 300` fits); 13 tests. CI loads it twice and checks the counts |
| S2-T15 QA | ✅ Done (CI run pending) | New E2E `school-year.spec.ts`: director imports a 300-student file → 7A has 310 → the homeroom teacher sees 7A first on the phone home → opens the class (desktop + Android). Independent code review (below), all findings fixed |

### Verification

| Check | Result |
|---|---|
| Backend `mvnw verify` (JDK 25, H2) | **155 run · 0 failures · 9 skipped** (PostgreSQL tests → CI); coverage **93.3 % lines, 76.4 % branches** |
| Frontend `typecheck`, `lint`, `build` | Clean; all new routes build |
| Frontend tests | **172 passed** (35 files); coverage **91.8 % lines, 82.6 % branches** over lib, hooks and all app / academic / people / classes components. Gate raised to the TEST-PLAN target **80 / 70** |
| Synthetic data | 13 tests; 10,000 schools stream with the largest statement < 2 MB |
| E2E | 11 tests listed (login + new Sprint 2 flow); runs in CI only (PM decision). The test's .xlsx was checked against the real upload check and template reader |
| Secret scan (gitleaks, working tree) | 13 hits, all in `src/frontend/.next/` (Next.js generated preview keys; git-ignored build output) — no secrets in source |

### Independent code review (code-reviewer agent, read-only) — all findings fixed

| # | Severity | Finding | Fix |
|---|---|---|---|
| 1 | **Critical** | Import checks ran outside a transaction → on PostgreSQL row-level security had no scope: every class name "invalid", existing codes not seen → write failed, retried, generic error | Checks run in a read-only transaction under the worker's system scope (student + staff import). H2 could not show this (no RLS); the CI E2E import with a class column covers it on PostgreSQL 18 |
| 2 | High | A job retried after its write committed (e.g. Redis error after commit, or marking SUCCEEDED failed) would import the students again; outcome updates could overwrite a newer attempt | Imports record their result inside the write transaction and return it on retry (`JobContext.recordResult / recordedResult`); `succeed / fail / retryLater` only update a job still locked by the same worker; cache errors after commit are caught |
| 3 | High (perf) | `/me/teaching` scanned all current-year classes nationwide (OR + EXISTS) | Starts from the teacher's own classes (union of homeroom + assignments) |
| 4 | Medium | Class list called Redis directly → 500 when Redis is down | Cache get / put / evict wrapped; falls back to the database (NFR-AVAIL-04) |
| 5 | Medium | Student code used at another school → hidden by RLS → 500 instead of 409; race on main contact → 500 | Code count via `SystemReads`; duplicate-key on links → `PRIMARY_GUARDIAN_EXISTS` / `GUARDIAN_ALREADY_LINKED` |
| 6 | Low | Staff list chose the permission without the school | STAFF_MANAGE for this school, else STUDENT_VIEW |
| 7 | Low | Class list kept an old homeroom name for up to 1 h | Cleared after staff name change or assignment end |
| 8 | Low (perf) | Student / staff lists sorted the whole school per page | `V67`: indexes `(school_id, id)` (H2 copy added) |

Also from the screen work: list cache key now includes the API path; an emptied phone clears it on staff / guardian edit; one process runs background jobs on a developer PC / CI (`local` profile — servers keep separate worker pods).

### 7-dimension self-evaluation (Skill 04 §6)

| Dimension | Weight | Score | Why |
|---|---|---|---|
| Completeness | 20 % | 85 | All 15 tasks built; the new E2E and the PostgreSQL tests have not run yet (repository not on GitHub — RA-1-03 still open) |
| Traceability | 15 % | 95 | `// req:` on every file, log per part, ADR-002 / 004 / 007 / 008 notes |
| Security | 20 % | 85 | Class S encryption + audited reads, CSRF fixed, review findings fixed; but the RLS fixes are proven only by reasoning + CI-to-come, and uploads are not virus-scanned (RISK-022) |
| Performance | 10 % | 80 | Indexed keyset lists, no nationwide scans, streamed data generator; still no load test (k6, Sprint 1 carry-over) |
| Readability | 15 % | 90 | Bilingual Javadoc, small components, Khmer / English texts in area files |
| Standards | 10 % | 95 | Agents stayed in their write scopes; migration rule kept (V67); no secrets |
| Test coverage | 10 % | 90 | Backend 93 / 76, frontend 92 / 83 (gate raised); PostgreSQL + E2E only in CI |
| **Total** | | **88** | Below 90 → PM escalation (Skill 04 §6) |

**What raises the score to ≥ 90:** push to GitHub so CI runs once (PostgreSQL RLS tests, the new import E2E on PostgreSQL, synthetic load) — this alone moves Completeness and Security to about 92 → total ≈ 91; then the k6 load test on the 10,000-school synthetic set.

---

## Gate decision (2026-12-07)

| Item | Decision |
|---|---|
| Sprint 2 gate | **Approved by PM at 88 / 100** (target 90 not reached; same handling as Sprint 1 at 87) |
| Carried into Sprint 3 | RA-1-03 GitHub repo + first CI run (PM) · RA-2-01 API tests on PostgreSQL in CI · RA-2-02 coverage include by pattern · RA-2-03 idempotent-job checklist · k6 load test · RISK-022 virus scan |
