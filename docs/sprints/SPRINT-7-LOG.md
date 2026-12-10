# Sprint 7 Log — Transfers, History, Reports and Operations

> **Sprint**: 7 (weeks 17–18) · **Plan**: [sprint-7-tasks.md](../design/sprint-7-tasks.md) (AGREED by PM 2026-12-10)
> **Tracking**: flow project *Daily Work* (1037205) — Sprint 7 Parts A–D
> **Status**: In progress — Part A started 2026-12-10. S7-T01 waits for the PM's backend restart on `sms_load`.

---

## PM decisions at the start (2026-12-10)

| Item | Decision |
|---|---|
| Sprint 7 start | "start Sprint 7" — task list agreed |
| Notification retention | 1 year (ADR-010 #13 corrected from 90 days) |
| Transfer view before accepting | Summary only: name, code, gender, date of birth, grade, sending school, yearly history summary |
| School dashboard | Today's attendance figures live (cached about 1 minute); the rest from the nightly refresh with `dataAsOf` |
| S7-T01 | The PM restarts the backend on current code against `sms_load` and says when it is up |

## Part A — Carry-overs and data model

| Task | Status | Evidence |
|---|---|---|
| S7-T01 Full-scale Telegram load run | ⏳ Waiting for the PM (backend restart) | — |
| S7-T02 Data model | ✅ Done | `V78__transfers_history_reports` (H2 copy: tables and the view): <ul><li>`student_transfers`: types `LEVEL_CHANGE` / `MID_YEAR` / `BETWEEN_YEARS` / `FROM_OUTSIDE` / `TO_OUTSIDE`, letter number, status, reject reason, who / when; **one waiting transfer per student** (partial unique index, BR-013); checks for the school pair per type, reject reason, decision time; indexes for incoming (waiting only), outgoing, per student</li><li>`prior_education_records` (year `YYYY-YYYY` checked, school in or outside the system, one row per student / year / grade so an import can run twice), `national_exam_results` (Grade 9 / 12, one per student / year / exam, pass list index per school), `student_certificates`</li><li>`v_student_history` (`security_invoker`: the reader's RLS applies): prior years + enrollments with the year result and average, one timeline</li><li>`report_school_grade_summary` (per school / year / grade, totals and female for students, repeaters, dropouts, ID Poor, disability; transfers in / out; `refreshed_at`; district / province copied for one-range dashboards) and `report_refresh_runs`</li><li>**RLS**: a transfer row is seen by both schools; the receiving school sees **no student data** until it accepts (summary only through the service, PM 2026-12-10); history rows follow the student; exam results also stay with the school they were sat from; families read their child's prior years, exams and certificates, never transfers; summaries read inside the area, written only by system sessions</li></ul>New `PostgresMigrationTest.transfersHistoryAndSummariesFollowTheirRules` — CI 48448288492 green (PostgreSQL 18) |
| S7-T03 Sprint 6 follow-ups + temp password expiry | ✅ Done (CI 48450186557 green) | <ul><li>(a) RA-6-02: backend README checklist #14 (IDs from `integer` / `smallint` columns; jobs checked `SUCCEEDED`, RA-6-01)</li><li>(b) RA-6-04: every judged request in the four load scripts has a `http_reqs{name:…} count>0` threshold; load README "Rules for every load script"</li><li>(c) RA-6-05: a national announcement is split into **one job per province** (dedupe key keeps each user to one message); test `aNationalAnnouncementIsSentOneProvinceAtATime`</li><li>(d) RA-6-06: `MockTelegramApi` refuses to start outside the `local` / `test` profiles; `MockTelegramApiGuardTest`</li><li>(e) minor 6: edit / remove checks the scope every time, also for the author; test `theAuthorCannotEditAfterLosingTheScope`</li><li>(f) minor 8: the parent home shows parents' announcements, the student home students' ones; the 60 s summary cache is kept per audience; test `parentAndStudentHomesShowOnlyTheirOwnAudience`</li><li>(g) **RA-5-06**: `V79` `users.temporary_password_expires_at`; temporary passwords work **72 h** (`app.security.password.temporary-ttl`); after that the login answers `401 TEMP_PASSWORD_EXPIRED` — only after the right password — and is recorded in the login history; the first super admin has no limit; changing the password clears it. **Re-issue**: `POST /guardians/{id}/account/password-reset` and `/students/{id}/account/password-reset` (API-STU-10b; same scope rule as making the login, sessions end, audited); staff through the existing user reset. Screen button → S7-T10</li></ul>Backend `mvnw verify` (H2): **310 tests, 0 failures**; coverage gates met |

## Part B — Features

| Task | Status | Evidence |
|------|--------|----------|
| S7-T04 Transfers between schools | ✅ Done | <ul><li>`V80`: `student_transfers.ended_enrollment`; school name search index (trigram); transfer list indexes `(school, id desc)` for the cursor lists</li><li>API-TRF-01..04 (`TransferController`, tag "21 Transfers"): request (`POST /transfers`), incoming / outgoing list per school, detail, school search, accept / reject / cancel with a version</li><li>Request: the student row is locked; one waiting transfer per student (`409 TRANSFER_PENDING`); the active enrollment ends as `TRANSFERRED_OUT` (or `COMPLETED` for a Grade 6 / 9 level change); `TO_OUTSIDE` is accepted at once</li><li>The receiving school sees a **summary only** (PM 2026-12-10) until it accepts; on accept the enrollment and the student's school change in one system write after the scope check, the row is locked and re-checked (`409 TRANSFER_NOT_PENDING`, `ALREADY_ENROLLED`), three audit records, caches dropped. Reject / cancel give the old enrollment back</li><li>ADR-011 (PROPOSED): `SystemWrites` only after the user's scope check; row lock; audit</li><li>Fix found on the way: `TelegramSender.stop()` now waits for the poller, so a claim in flight cannot leave messages leased after stop (the full suite failed by order)</li></ul>`TransferIntegrationTest` (5, including two accepts at once: one wins) + `PostgresApiIntegrationTest.transferUnderRowLevelSecurity` (CI). Backend `mvnw verify` (H2): **316 tests, 0 failures** |
