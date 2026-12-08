# Sprint 3 Log — Attendance

> **Sprint**: 3 (weeks 9–10) · **Plan**: [sprint-3-tasks.md](../design/sprint-3-tasks.md) (AGREED by PM 2026-12-07)
> **Tracking**: flow project *Daily Work* (1037205) — Sprint 3 Parts A–D
> **Status**: IN PROGRESS — Part A ✅, Part B ✅, Part C ✅ (2026-12-08, E2E 7 pending its first CI run); Part D open

---

## Part A — CI follow-up and attendance data model (started 2026-12-07)

| Task | Status | Evidence |
|---|---|---|
| S3-T01 First full CI run | In progress | First push found and fixed: `config/` ignore rule hid the Java package `kh.sms.shared.config` (backend could not compile), pnpm 12 build-script approvals, `next typegen` before `tsc`. Verified on a clean copy of the tracked files. Frontend, migrations, Helm, testdata, Security, CodeQL green on GitHub; backend fails inside the tests — logs need `gh auth login` (PM) |
| S3-T02 PostgreSQL API tests in CI | Open | — |
| S3-T03 Coverage by pattern + job checklist | ✅ Done | `vitest.config.mts` counts `src/{lib,hooks,components,app}/**` (ui, layouts, types, fixtures excluded). This exposed 25 untested pages; tests added (frontend **279 tests, 94.6 % lines / 86.1 % branches**). Job checklist: ADR-007 implementation notes + backend README. Six page bugs found by the new tests were fixed (clearing phone / email on "My account" and user pages — backend now treats `""` as clear; default school on "New user"; accessible names on the school filters; error row on Locations; "required" text on change password; "New user" only with `USER_MANAGE`) |
| S3-T04 Attendance data model | Built (CI check pending) | `V68`: `school_week_days` setting (Mon–Sat), `holidays`, `attendance_sessions` (one per class and day) + `attendance_records` (only late / absent), **partitioned by academic year** with a default partition as safety net, `ensure_attendance_partitions(year)` (owner rights, called by `CalendarService.createYear` and the synthetic data), RLS per school. H2 copy. Applied on local PostgreSQL 18. New PostgreSQL test runs in CI |

### Decisions in Part A

| Item | Decision | Reason |
|---|---|---|
| Year partitions | Created by a `SECURITY DEFINER` function the app calls when a year is created; default partition catches anything else | The app role keeps no DDL rights; a save never fails for a missing partition |
| Coverage scope | All pages counted, nothing excluded but generated UI parts, layouts, types and test data | RA-2-02: a hand-kept list hid untested code twice |

### Part A — results after the first green CI (2026-12-07)

| Item | Result |
|---|---|
| First fully green CI (`fa20aa4`) | backend (H2 + PostgreSQL), frontend, migrations, synthetic data, Helm, **E2E on Chrome + Android**, Security, CodeQL |
| Bugs found by running on real PostgreSQL | V69: a monthly test without a month passed the database check (NULL in a CHECK); year partitions were not created (bigint vs integer function argument); E2E selectors hit pages Next.js keeps alive hidden (login form also cleared after login now) |
| Deploy | Image scan blocked the web image: 5 fixable HIGH (OpenSSL, zstd) in `node:26-slim` → runtime images now install OS security fixes; npm removed from the web image (`b939f60`) |
| S3-T02 | ✅ `PostgresApiIntegrationTest` (6 tests incl. attendance) on its own database as a member of `sms_app`; CI fails if skipped |
| S3-T04 | ✅ proven in CI |
| S3-T01 | ✅ Done 2026-12-08: CI green on main; Deploy pushed both images; branch protection on main (backend, frontend, migrations, e2e, secrets required; admin may push); Dependency graph + Dependabot alerts on; Dependabot: #1 backend minor and #4 @types/node merged, #2 POI 6 approved by PM (merges when its re-run CI is green), #6 frontend minor follows when green, #5 TypeScript 6 on hold for testing |

## Part B — Attendance APIs (2026-12-08)

| Task | Status | Evidence |
|---|---|---|
| S3-T05 School days + holidays | ✅ Done | `SchoolDaysService`: school week as the `school_week_days` setting (Mon–Sat), national holidays; one cached value (24 h) answers "is this a school day" without a query. API-CAL-08/09: read for everyone, week change by nationwide SYSTEM_ADMIN, holidays by nationwide CALENDAR_MANAGE, audited |
| S3-T06 Attendance sheet | ✅ Done | API-ATT-01/02. Sheet: students enrolled on the date (BR-026), PRESENT unless marked, `taken`, `version`, `editable` + reason. Save: one transaction, replaces the late / absent list, `version` required once taken, unique per class and day (a parallel first save gets VERSION_CONFLICT). Rules: assigned teacher only — homeroom or subject teacher (BR-023, `NOT_ASSIGNED_TO_CLASS`); CLASS_MANAGE users any class of their school; teachers today + 3 days back, director any date of the year (BR-025 / AMB-001, `ATTENDANCE_TOO_OLD`); no future date, inside the class's year, school day (BR-024, new code `ATTENDANCE_NOT_SCHOOL_DAY`); only students of the class on that date (`STUDENT_NOT_IN_CLASS`). Corrections audited with before / after, first entry not |
| S3-T07 Reports | ✅ Done | API-ATT-03 director's daily status (one query per school: taken / not taken, counts), API-ATT-04 a student's marks in a range (≤ 1 year), API-ATT-05 monthly totals per student (school days only, not after today) |

### Verification

| Check | Result |
|---|---|
| Backend `mvnw verify` with PostgreSQL 18 (as CI) | **170 run · 0 failures · 0 skipped** |
| New tests | `AttendanceApiIntegrationTest` (4: take + correct + audit, every rule, reports, school week + holidays), PostgreSQL attendance test through the app role (RLS + year partition) |

### Decisions in Part B

| Item | Decision | Reason |
|---|---|---|
| "Today" | Cambodia time (`SchoolTime`, UTC+7); the server clock stays UTC | At 06:30 in Phnom Penh it is still yesterday in UTC — attendance would be refused as a future date |
| Who may take attendance | Teachers: classes they teach or are homeroom of; users with CLASS_MANAGE for the school (director, admin staff): any class | BR-023; admin staff help when a teacher is absent |
| Who may correct old dates | Role SCHOOL_DIRECTOR of the school, or a nationwide role | AMB-001 says "only the director" |
| Leave date | A student counts up to and including `left_on` | BR-026 "between enrollment and leave date" |
| Holiday added after attendance was taken | Records stay; monthly totals skip that day | Totals count school days only |

## Part C — Attendance screens (2026-12-08)

| Task | Status | Evidence |
|---|---|---|
| S3-T08 Teacher attendance screen, phone-first | ✅ Done | Menu **Today** (`/attendance/today`, teachers) and a **Take attendance** button on every "My classes" card and on the class page open today's sheet (`/attendance/classes/{id}?date=`). Everyone present by default; one tap cycles a student late → with permission → without permission → present (rows ≥ 64 px, status as text, not colour only); optional note per late / absent student; sticky Save bar with live counts; "already taken at hh:mm" banner; read-only reasons from the server's `notEditable` code (too old, not a school day, not your class …). Date picker and day arrows limited to today and 3 days back (teachers) or the whole year (director, AMB-001), always in Cambodia time. Save retries on a weak connection (no answer, 5xx, `REQUEST_IN_PROGRESS`; 1 s, 2 s, 4 s) with **the same Idempotency-Key**; a changed list gets a new key; `VERSION_CONFLICT` reloads the sheet |
| S3-T09 Director screens | ✅ Done | **Attendance** menu (`/attendance`, needs ATTENDANCE_VIEW + CLASS_MANAGE or a report-view permission): counts (taken / not taken / absent / late), one card per class with taken time, counts, links to the sheet and the month; "only classes not taken" filter; nationwide users pick a school. **Monthly totals** (`/attendance/classes/{id}/summary?month=`): per student late / excused / absent / total, school days vs days taken with a warning for missing days, Khmer digits, **Print** (menu, top bar, Save bar and toasts hidden when printing). **School days** tab in Academic setup: school week (edit: nationwide SYSTEM_ADMIN) and holidays (add / delete: nationwide CALENDAR_MANAGE); school roles read only |

### Verification

| Check | Result |
|---|---|
| Frontend `test:coverage` | **70 files · 318 tests pass** — lines **94.8 %**, branches **86.8 %** (was 94.6 / 86.1) |
| New tests | `lib/attendance` (Cambodia date, 3-day / year window, retry with the same key), sheet (tap cycle, notes, save body, banner, read-only reasons, conflict, errors, Khmer digits), Today, daily status, monthly totals, school-days tab, 4 page tests, menu, "Take attendance" links on My classes and the class page |
| `typecheck`, `lint` | clean |
| E2E 7 (`e2e/attendance.spec.ts`, Android) | Director imports 30 students into 8A of school 00008 (→ 40); teacher t002 on the phone: Today → 8A → 3 marks → Save, asserted **< 60 s**; reload shows the marks; director's daily status shows 8A taken. Runs in CI |

### Found and fixed in Part C

| Item | Fix |
|---|---|
| Student / staff import and enrolment defaults used the **server date (UTC)** | `StudentImportService`, `StaffImportService`, `ClassService` (enrol / leave defaults) now use `SchoolTime.today` — before 07:00 in Phnom Penh students were enrolled "yesterday" |
| CI synthetic data was always school year **2025-2026** (ended 31 Aug 2026) | CI now loads the school year that contains today in Cambodia (Nov–Aug); in Sep–Oct the coming year, and the attendance E2E skips |

### Decisions in Part C

| Item | Decision | Reason |
|---|---|---|
| Menu | Teachers: **Today** (their classes). Directors, admin staff with CLASS_MANAGE and offices: **Attendance** (whole school) | Proposal §5.1: the teacher menu stays short |
| Tap order | Present → Late → With permission → Without permission → Present | Late is the most common mark; four taps return to present |
| Retry | Only when the server did not refuse (no answer, 5xx, still running) | A refusal (e.g. too old) cannot succeed on retry |
