# Sprint 7 Task List — Transfers, History, Reports and Operations

> **Sprint**: 7 (weeks 17–18) · **Plan**: [DEV-PLAN §4.2](DEV-PLAN.md) — E9, E10 (rest)
> **Goal**: a school **transfers** a student to another school, which finds the **same student record**, accepts them into a class and sees their **whole history from Grade 1** (including years before the system, certificates and Grade 9 / 12 national exam results). The director sees a **school dashboard**; district (and province / national) officers see **dashboards** and export the **enrollment report** (in the district office form layout, once the PM provides it), from data refreshed **every night**. Authorized users read the **audit log** by record or by user, and **retention jobs** delete what the data lifecycle says must go. A **full regression** closes the build phase before the Quality phase (G3).
> **Requirements**: FR-TRF-001..005 · FR-STU-006/007 · FR-RES-006 · FR-RPT-001..005 · FR-OPS-001 · NFR-OPS-RET, NFR-OPS-AUDIT · BR-008, BR-010..014, BR-041, BR-056, BR-060..062 · API-TRF-01..05/07/08, API-STU-11, API-NEX-01..03, API-RPT-01..07, API-AUD-01/02 · BUSINESS-REQUIREMENTS §4 (data lifecycle)
> **Status**: **AGREED** (PM, 2026-12-10 — "start Sprint 7"; the decisions below)
> **PM decisions (2026-12-10)**:
> - **Notifications are kept 1 year**, then the retention job deletes them (ADR-010 #13 corrected from 90 days; the data lifecycle says 1–2 years).
> - **Before accepting a transfer the receiving school sees a summary only**: name, code, gender, date of birth, grade, the sending school and a yearly history summary (grade, school, promoted / repeat). No scores, attendance, guardians or contact data until it accepts.
> - **School dashboard: today live.** Today's attendance rate and classes missing attendance are read live from the school's own rows (cached about 1 minute); everything else comes from the nightly refresh with `dataAsOf`.
> - **S7-T01**: the PM restarts the backend on the current code against `sms_load` and says when it is up.
>
> **Carried over from Sprint 6**:
> - **Task 1 (PM 2026-12-10)**: the full-scale S6-T11 Telegram run (RA-6-08) → S7-T01.
> - S6-T12 known answers from an official sheet + report book layout (RA-6-07) → S7-T13.
> - RA-6-02 review checklist (nullable IDs from `integer` columns), RA-6-04 load-smoke rules, RA-6-05 national fan-out in batches, RA-6-06 mock Bot API startup guard, review minors 6 (edit rights after losing scope) and 8 (`forChild` audiences) → S7-T03.
> - RA-5-06 temporary passwords expire and can be re-issued (due before the pilot) → S7-T03.
> - RA-6-01 every job a PostgreSQL API test queues is checked `SUCCEEDED` → every new job this sprint.
> - RA-5-03 local Redis like the servers — PM tool choice, not blocking.
>
> **Not in Sprint 7**:
> - Moving 2-year-old audit rows and 5-year-old enrollments / scores / attendance to an archive: no pilot data will be that old before 2028. The archive is designed (ADR) and the job is a Quality-phase item.
> - Public certificate check (API-TRF-06, phase L) and scholarships (API-SCL).
> - Ops alerts to a Telegram ops group (NFR-OPS-MON) → with monitoring in the Quality phase.

---

## 1. Tasks

### Part A — Carry-overs and data model

| ID | Task | Owner (agent) | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S7-T01 | **Full-scale Telegram load run** (S6-T11, PM 2026-12-10): `sms_load` with `--telegram`, 100 schools, a backend on Sprint 6 code, `telegram-fanout.js` with `RESULTS=1` (results ready + announcements + webhook burst); and a morning of absence alerts (`absence_alert_delay_minutes = 0`) | qa-engineer (+ PM: backend restart or what the run needs) | PM | ADR-010, TEST-PLAN §6 | Report in the sprint log: no loss, no double, ≤ 30 / s per bot, ≥ 1 s per chat, webhook p95 ≤ 1 s, time for 1M messages |
| S7-T02 | Flyway (from **V78**): <ul><li>**student_transfers** (DB §4.13): from / to school and enrollment, type `LEVEL_CHANGE` / `MID_YEAR` / `BETWEEN_YEARS` / `FROM_OUTSIDE` / `TO_OUTSIDE`, reason, **transfer letter number**, status `REQUESTED` / `ACCEPTED` / `REJECTED` / `CANCELLED`, reject reason, who / when; **one waiting transfer per student** (partial unique index, BR-013)</li><li>**student_certificates**, **prior_education_records**, **national_exam_results** (Grade 9 / 12)</li><li>**v_student_history** (prior years + enrollments + results + transfers + exams, one timeline)</li><li>**report summary tables** per school, year and grade (total / female, repeaters, dropouts, ID Poor, disability; transferred-out not counted twice, DB §6) with `refreshed_at`</li><li>RLS: the receiving school sees a transferred student only through a waiting transfer, and then **only the summary** (PM 2026-12-10) until it accepts</li></ul>H2 copy; indexes named per query | data-model-designer → backend-developer | — | DB §4.13, §6, BR-010..014, BR-060/061 | Migrates on PostgreSQL 18; RLS tests: school C sees nothing; school B sees only what the transfer allows |
| S7-T03 | Sprint 6 follow-ups: (a) RA-6-02 checklist item; (b) RA-6-04 smokes fail on empty measurements; (c) RA-6-05 national announcement fan-out in batches (one job per province); (d) RA-6-06 startup fails when the mock Bot API is on outside the local profile; (e) minor 6: edit / remove re-checks the scope; (f) minor 8: `forChild` uses the parents' audience only; (g) **RA-5-06**: temporary passwords expire after 72 h (configurable) and can be re-issued; expired → `TEMP_PASSWORD_EXPIRED` | backend-developer + security-auditor | — | RA-6-02..06, RA-5-06, review minors | Tests for each; README checklist updated |

### Part B — APIs

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S7-T04 | **Transfers** (API-TRF-01..04): the sending school requests (ends the enrollment `TRANSFERRED_OUT`, or `COMPLETED` after grade 6 / 9 — `LEVEL_CHANGE`), with the letter number; the receiving school lists incoming, finds the student **by code**, accepts into one of its classes (new enrollment on the same student, one transaction) or rejects with a reason; the sender cancels (the enrollment comes back). Families follow the student to the new school. One waiting transfer per student (`TRANSFER_PENDING`). Audited | backend-developer + security-auditor | S7-T02 | FR-TRF-001..004, BR-010..014 | Tests: double request → 409; two accepts at once → one wins; cancel restores; parents see the new school; reports don't count the student twice |
| S7-T05 | **History, prior education, certificates** (API-STU-11, API-TRF-05/07/08): the timeline from Grade 1 (prior years, enrollments, results, transfers, exams, certificates); add / edit prior years and certificates; **import prior years from Excel** (job, row-by-row errors, like the student import) | backend-developer | S7-T02 | FR-STU-006/007, FR-TRF-005, BR-008 | Tests: timeline order and sources; import errors per row; another school only through a transfer |
| S7-T06 | **National exam results** (API-NEX-01..03, FR-RES-006): enter or import Grade 9 / 12 results (from the official published lists — format in §4), matched to the student by code; the student's results; the school's pass list. Shown in the history and to the family | backend-developer | S7-T02 | FR-RES-006, BR-041 | Tests: unmatched rows reported, not guessed; family sees only its own child |
| S7-T07 | **Dashboards and reports** (API-RPT-01..05, 07): **nightly refresh job** of the summary tables (system scope, one school at a time, `dataAsOf` on every answer, FR-RPT-005); school dashboard (students by grade and gender, today's attendance rate, classes missing attendance, score entry progress — **today's figures live**, PM 2026-12-10); district / province / national dashboards (per school / district / province); enrollment report; dropout report | backend-developer | S7-T02 | FR-RPT-001..005, BR-060/061, AMB-005 | Tests: numbers match a hand count on fixed data; officer sees only their area; `dataAsOf` present; a transfer does not double count |
| S7-T08 | **Enrollment report export** (API-RPT-06): Excel and PDF (job), **in the district office form layout** (BR-062) once EXT-010 arrives; until then the columns of DB §6 in a plain layout | backend-developer | S7-T07, PM (EXT-010) | FR-RPT-002, BR-062 | Excel / PDF made by the worker; compared with the real form when it arrives |
| S7-T09 | **Audit views and retention** (API-AUD-01/02, NFR-OPS-RET): history of one record; what one user changed (date range ≤ 31 days); scope: a director sees their school's records only; personal data shown masked as in the API. **Retention jobs** (nightly, batched, logged): guardian contact data **1 year after** the last linked student left (the student record stays); login history 1 year; one-time codes and sessions 30 days after expiry; import files and PDFs 30 days; notifications **1 year** (PM 2026-12-10) | backend-developer + security-auditor | — | FR-OPS-001, BR-056, NFR-OPS-RET, NFR-OPS-AUDIT | Tests: each rule deletes exactly what it should and nothing else; deletions audited as counts; audit search ≤ 31 days |

### Part C — Screens

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S7-T10 | **Student screens**: transfer out (reason, letter number, to school), incoming transfers (find by code, accept into a class, reject with reason), outgoing (cancel); **History** tab (timeline Grade 1 → 12 with sources), prior years (add / import), certificates, national exams; "new temporary password" on the guardian and student login panels (API-STU-10b, from S7-T03) | frontend-developer | S7-T04..06 | FR-TRF-*, FR-STU-006/007, FR-RES-006 | Component tests; Khmer / English; Khmer digits |
| S7-T11 | **Dashboards, reports, audit**: school dashboard on the director's home; district / province / national dashboards with the export button; "data as of"; audit log screen (by record, by user); "Reports" replaces the coming-soon menu entry | frontend-developer | S7-T07..09 | FR-RPT-001..005, FR-OPS-001 | Component tests; phone and desktop |

### Part D — Load, QA

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S7-T12 | **Load** (early): nightly refresh for **10,000 schools** (time, database load; must finish before 06:00), dashboards and reports at peak (officers on report day) from the summary tables, transfer accept under concurrency; CI smoke | qa-engineer | S7-T04, S7-T07 | NFR-PERF, DB §8 | Report in the sprint log; refresh time extrapolated; thresholds fail when no work is done |
| S7-T13 | **Known answers from a real sheet** and **report book layout** (S5-T12 → S6-T12, carried over) | qa-engineer | PM inputs | EXT-001/002, FR-RES-001/004 | Test passes, or every difference is decided by the PM |
| S7-T14 | **Sprint 7 QA and full regression**: E2E "transfer A → B: B finds the student by code, accepts, sees the history; the parent sees school B"; E2E "director dashboard; district officer exports the enrollment report"; cross-feature E2E (transfer → attendance and results at the new school → reports count once); all earlier E2E on desktop and Android; coverage; independent code review and security review (transfers across schools, audit access, retention); 7-dimension self-evaluation; retro | qa-engineer + code-reviewer + security-auditor | All | TEST-PLAN §3–4, DEV-PLAN §4.2 "full regression" | Coverage ≥ 80 / 70; review findings fixed; score ≥ 90 or escalation |

## 2. Task DAG

```mermaid
flowchart LR
  T01[T01 full Telegram load run]
  T02[T02 transfers, history, exams, summary tables] --> T04[T04 transfers]
  T02 --> T05[T05 history, prior years, certificates]
  T02 --> T06[T06 national exams]
  T02 --> T07[T07 dashboards + nightly refresh]
  T07 --> T08[T08 enrollment export]
  T03[T03 Sprint 6 follow-ups, temp password expiry]
  T09[T09 audit views + retention jobs]
  T04 & T05 & T06 --> T10[T10 student screens]
  T07 & T08 & T09 --> T11[T11 dashboards, reports, audit screens]
  T04 & T07 --> T12[T12 load]
  T13[T13 known answers, layout]
  T01 & T03 & T10 & T11 & T12 & T13 --> T14[T14 QA + full regression]
```

## 3. Design notes

- **One student record for life.** A transfer never copies a student: the receiving school gets a new enrollment on the same record, so the history follows. Finding the student is by **student code** only (no name search across schools: privacy).
- **Reports read summary tables, never the live tables.** The nightly job fills one row per school, year and grade; dashboards and exports read those rows (fast at 10,000 schools) and show `dataAsOf`. Only the school dashboard's "today" figures (attendance rate, classes missing attendance) are read live, from one school's indexed rows.
- **Counted once.** A transferred-out enrollment is excluded from the sending school's totals; dropouts are counted where the student left.
- **Retention deletes in small batches** at night, each run logged with counts (not names), so a mistake shows at once and never locks big tables.
- **Audit is read-only** (append-only table, no update / delete grants); searching by user needs a date range so a search never scans years of rows.

## 4. Needed From the PM in Sprint 7

- [x] Agreement on this task list — 2026-12-10 ("start Sprint 7").
- [ ] **S7-T01**: the PM restarts the backend on the current code against `sms_load` (agreed 2026-12-10) — waiting for "it is up".
- [x] Notifications retention — **1 year** (2026-12-10).
- [x] Before accepting a transfer — **summary only** (2026-12-10).
- [x] School dashboard — **today live**, the rest nightly (2026-12-10).
- [ ] **EXT-010** district office form samples (for S7-T08), and a sample of the **official published Grade 9 / 12 results** (for the S7-T06 import format).
- [ ] Carried: S7-T13 inputs (official filled score sheet, EXT-001, EXT-002, official report book).
- [ ] Open from Sprint 6: per-bot pause after 300 wrong link codes an hour; national STAFF announcements for district / province officers.
