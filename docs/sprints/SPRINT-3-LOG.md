# Sprint 3 Log — Attendance

> **Sprint**: 3 (weeks 9–10) · **Plan**: [sprint-3-tasks.md](../design/sprint-3-tasks.md) (AGREED by PM 2026-12-07)
> **Tracking**: flow project *Daily Work* (1037205) — Sprint 3 Parts A–D
> **Status**: IN PROGRESS — Part A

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
