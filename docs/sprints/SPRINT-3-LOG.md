# Sprint 3 Log — Attendance

> **Sprint**: 3 (weeks 9–10) · **Plan**: [sprint-3-tasks.md](../design/sprint-3-tasks.md) (AGREED by PM 2026-12-07)
> **Tracking**: flow project *Daily Work* (1037205) — Sprint 3 Parts A–D
> **Status**: DONE — Part A ✅, Part B ✅, Part C ✅ (2026-12-08, CI green on `d5dcd32`); Part D ✅ (2026-12-08, CI green on `1f0a853`: E2E 12 passed incl. E2E 7 with monthly totals — 41 students in 0.8 s; load smoke 151 saves, 0 errors, sheet p95 16 ms / save p95 39 ms); **gate approved by PM 2026-12-08 (score 91)**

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
| E2E 7 (`e2e/attendance.spec.ts`, Android) | Director imports 30 students into 8A of school 00008 (→ 40); teacher t002 on the phone: Today → 8A → 3 marks → Save, asserted **< 60 s**; reload shows the marks; director's daily status shows 8A taken. **CI: passed — 41 students saved in 0.9 s** (E2E 6 fixed to click the class link, not the new button) |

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

## Part D — Load, file safety and Sprint QA (started 2026-12-08)

| Task | Status | Evidence |
|---|---|---|
| S3-T10 Attendance history in the synthetic data | ✅ Done | `src/infra/testdata/attendance.mjs`: `--attendance-weeks N` (0–52) adds the last N weeks of school days **before today** (Cambodia): one session per class and day, taken by the homeroom teacher (else the director) at 07:15, about 5 % of students marked (2 % late, 1.5 % absent with permission, 1.5 % without), stable per student and day. Only `SYN-` schools, only school days (`school_week_days`, holidays skipped), only inside the year; today is left free for the load test and E2E; safe to load twice. One small statement per day, so it stays light at 10,000 schools. 5 new tests (`node --test`: 18 pass). CI loads 3 weeks and fails when the marked share is not about 5 % |
| S3-T11 First load test (k6) | ✅ Done | `src/infra/load/attendance-morning.js` + README: each virtual user is one synthetic teacher (own session, own client address), fixed arrival rate, GET sheet + PUT save with `version` and `Idempotency-Key`; thresholds = NFR-PERF-02/03 and errors < 0.1 %. **CI**: 30-second smoke after E2E (30 teachers, 5 rounds/s, k6 checksum verified) |
| S3-T12 Virus scan of uploads (RISK-022) | ✅ Done | `VirusScanner` (interface) + `ClamdScanner` (ClamAV daemon, `INSTREAM` over TCP, 64 KB chunks, timeout). `FileService.upload` scans **after** the `.xlsx` checks and **before** anything is stored, outside the transaction (no database connection held while scanning). Infected → `FILE_REJECTED` (422) + warning log (signature, user ID, size, no file name). Scanner unreachable / error / timeout → `SERVICE_UNAVAILABLE` (503), never stored unscanned. Settings `app.files.virus-scan.mode` (`NONE` on the PC, CI and dev; `CLAMD` in Helm `values.yaml`, `clamav:3310`). Tests with the EICAR test file against a fake clamd that speaks the real protocol (`ClamdScannerTest` 5, `VirusScanIntegrationTest` 3 through the API); the EICAR string is decoded at runtime so no source or class file contains it (developer antivirus). Risk register updated: deploying ClamAV in the data center stays open |

### S3-T11 — results (developer PC: 16 cores, backend + PostgreSQL 18 + Redis + k6 on the same machine)

Data: 100 schools, 1,000 teachers, 30,000 students, 3 weeks of history (18,036 sessions, 27,093 marks).

> **Compared with TEST-PLAN §6.** The plan asks for 60 min at normal load and 10 min at 2× on the staging
> cluster. There is no staging cluster yet, so these runs were on the developer PC: 2 min each at the normal rate
> (28/s) and at **3×** (85/s, above the 2× peak). The long runs on staging stay open for the Sprint 5 load test.

| Run | Sheet p95 / p99 | Save p95 / p99 | Saves/s | Errors |
|---|---|---|---|---|
| 28 rounds/s (NFR-SCALE-02 average), 2 min | 9.4 / 23.0 ms | 22.9 / 29.1 ms | 24.7 (13 % of teachers have no class) | **0 %** |
| 85 rounds/s (3× peak), 2 min, warm server | 25.4 / 103.7 ms | 74.6 / 173.0 ms | 74.1 | **0 %** |
| — same run, first 20 s (all 1,000 teachers log in) | 117 / 226 ms | 186 / 299 ms | | logins p95 3.8 s |
| — same run, after the logins | **7.5 / 10.8 ms** | **19.9 / 22.0 ms** | | |
| 85 rounds/s, server just started (cold JVM) | 281 / 674 ms ✗ | 331 / 706 ms ✗ | 72.2 | 0 % |
| **Final code** (after the review fixes), 85 rounds/s, warm | 46.8 / 147.3 ms | 131.7 / 254.3 ms | 74.2 | **0 %**, 0 failed logins |
| — first 20 s / after the logins | 155 / 211 → **8.2 / 10.3 ms** | 265 / 318 → **26.8 / 31.7 ms** | | logins p95 4.8 s |
| Final code, 15 s after start (cold) | 467 / 741 ms ✗ | 548 / 869 ms ✗ | 74.6 | 0 % — again the cold JVM (RA-3-05) |

**What it means for 100,000 teachers.** Taking attendance itself is cheap: once teachers are logged in, a sheet
takes under 10 ms and a save about 20 ms at the 3× peak, more than 10 times inside the limits. The expensive part
is **logging in**: each Argon2id check takes a full CPU core and about 19 MB of memory. Here 8 hash slots handled
1,000 logins in about 20 s, so roughly **6 fresh logins per second per core**. If every teacher logged in fresh at
the 3× peak (85/s), hashing alone would need about 14 cores across the API replicas. The API HPA (2–20 replicas,
0.5 core requested each, scaling at 65 % CPU) has to grow for that, so the replica size and the HPA should be
checked in the staging load test (Sprint 5). Most teachers keep their session from the day before, which lowers
this. A server that has just started is slow for its first seconds (cold JVM), so
deployments should not run between 6:30 and 8:30.

### Found and fixed in Part D

| Item | Fix |
|---|---|
| **A burst of logins exhausted the database pool** (85/s run: 381 × 500, `HikariPool … waiting=426`) | `LoginService` held a database connection (transaction) during the slow password check. It now reads the account and writes the result in two short transactions, with the check in between (`LoginServiceTest`, 3 tests). |
| Logins still starved the server: up to 200 Argon2 checks at once filled the CPU and the heap, so short transactions stalled and the pool timed out again (380 × 500) | New `BoundedPasswordEncoder`: at most half the CPU cores hash at once (`app.security.password.max-concurrent`, `wait-timeout` 10 s). Extra logins wait; after 10 s the answer is "busy, try again" (`SERVICE_UNAVAILABLE`). This applies to login, password change and imports (4 tests). Result: **0 server errors** at the 3× peak. |
| k6 cleared cookies every round, so all teachers lost their session | `noCookiesReset: true` in the script |
| Ingress allowed 6 MB request bodies, but uploads may be 10 MB (files of 6–10 MB got a bare nginx 413 instead of FILE_TOO_LARGE) | Helm `ingress.maxBodySize: 11m`, the same as Spring's `max-request-size` |
| On Windows, 1,000 simultaneous connections overflowed Tomcat's accept queue (249 "connection refused" in one run) | Only seen on Windows: Linux queues these connections instead of refusing them. The script counts the failed login and tries again in the next round, like the phone does. |

### Independent review of Part D (code-reviewer, read-only): REJECT → all 8 findings fixed

| # | Finding | Fix |
|---|---|---|
| 1 | **Lockout could be outrun**: the failure count was read before the hash (and now the wait for a hash slot) and written back as a number, so parallel wrong guesses overwrote each other | Counted in the database in one statement; a right password does not clear a lock set meanwhile (`LockoutCountingIntegrationTest` 3, incl. 5 parallel failures → locked) |
| 2 | Password change (and admin create / reset) hashed inside a transaction, now also waiting for a hash slot while holding a connection | `changePassword` hashes outside the transaction (the day-one peak: every teacher replaces the temporary password). Admin create / reset stay, one request at a time. Jobs: `SERVICE_UNAVAILABLE` is retried later, not failed (test) |
| 3 | The CI load smoke passed when no work was done (thresholds without samples) | `login_failed < 1` and `attendance_saved > 0` (`EXPECT_SAVES=0` only in September–October); proven: wrong password → exit 99 |
| 4 | Virus scan was off unless switched on | Default `CLAMD`; `NONE` only in the `local` (PC, CI) and `test` profiles and the dev cluster; warning at start when off |
| 5 | The upload to storage still ran inside the transaction | Stored first, row inserted in a short transaction, object removed if the insert fails |
| 6 | Fake clamd counted after answering (flaky test) | Counts before answering |
| 7 | History SQL searched a whole year partition per day (slow at 10,000 schools × 52 weeks) | One statement per day: `with se as (insert … returning …) insert into attendance_records … from se`. Same result on PostgreSQL (18,036 sessions, 27,093 records), loading twice changes nothing |
| 8 | E2E matched a student name as a substring | Exact cell match |

After the fixes: backend **190 tests, 0 failures** (93.9 % lines / 77.7 % branches), synthetic data 18. One run before showed a single failure in `ImportIntegrationTest` that did not come back in the next full run; watched as possibly flaky.

### Decisions in Part D

| Item | Decision | Reason |
|---|---|---|
| Logins measured apart from attendance | Thresholds apply to sheet and save only; login time is shown but not judged | NFR-PERF-02/03 are about the sheet. Logins are held back on purpose (bulkhead) to protect it |
| Bulkhead size | Half the CPU cores by default | The other half keeps serving attendance during a login burst |
| Scanner not answering | Refuse the upload ("busy, try again") | A file must never be stored unscanned on a server that is meant to scan. Imports are rare and can wait |
| CI load test | 30 s smoke only | A full-size test needs its own machine. The smoke catches API and script drift and large regressions |
