# Sprint 5 Task List — Report Books, Parents and Promotion

> **Sprint**: 5 (weeks 13–14) · **Plan**: [DEV-PLAN §4.2](DEV-PLAN.md) — E7
> **Goal**: the director **publishes** a class's results; a **parent logs in on the phone** and sees only their own children: summary, attendance by month, published results and the **report book** (screen and PDF, Khmer digits). The homeroom teacher writes a comment per student before publishing. At year end staff **promote** the school (preview first) and next-year enrollments are created.
> **Requirements**: FR-RES-002, FR-RES-004, FR-RES-005 · FR-PAR-002, FR-PAR-003 · FR-CLS-005 · BR-006, BR-007, BR-038..040, BR-051 · API-RES-04..09, API-PAR-01..05, API-STU-10, API-CLS-09 · NFR-PERF (report book cached) · UC-005 step 6, UC-006 (web part)
> **Status**: **AGREED** (PM, 2026-12-09 — "start Part A"; Sprint 4 gate approved at 91)
> **PM decisions (2026-12-09)**:
> - **YEAR results** are refused until every semester of the year has at least one locked test (`YEAR_NOT_READY`, with the semesters missing) — RA-4-06, done in S5-T08.
> - **Promotion suggestion**: PROMOTED when the YEAR average is **≥ 50 % of the maximum** (a setting), otherwise REPEAT. Staff can change each student before confirming.
> - **Leaving the school level** (end of grade 6 in a primary school, grade 9 in a lower-secondary school, grade 12): the student is marked **GRADUATED**; the new school enrolls them later, and their history stays linked.
>
> **Carried over from Sprint 4**:
> - S4-T10 known answers from an official sheet (waits for the sheet, EXT-001, EXT-002) → S5-T12.
> - RA-4-01 (indexes named per query), RA-4-03 (audit time), RA-4-04 (load script early), RA-4-05 (one "database now" helper) → S5-T02.
> - Open PM decision RA-4-06: YEAR results when a semester has no tests (needed for promotion).
>
> **Not in Sprint 5 (DEV-PLAN)**:
> - Telegram link code, "results published" message, Telegram bot questions (FR-PAR-001/004/005) → Sprint 6. In Sprint 5 the school gives the parent a username and temporary password.
> - National exam results (FR-RES-006), transfers, district reports → Sprint 7.

---

## 1. Tasks

### Part A — Data model, PDF decision, Sprint 4 follow-ups

| ID | Task | Owner (agent) | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S5-T01 | Flyway (from **V73**): <ul><li>**publication** per class, result type and period (published at / by, republished count) — `student_results.published_at` is set from it</li><li>**teacher comment** on `student_results` (max 500 characters, only before publishing)</li><li>**report book files** (one PDF per student and result, stored once, removed when results are republished)</li><li>**promotion**: `enrollments.year_result` (PROMOTED / REPEAT / GRADUATED), who / when</li><li>RLS for a **parent** (rows of their own children only) and a **student** (own rows only), next to the staff school rule</li></ul>H2 copy; indexes named per query (RA-4-01) | data-model-designer → backend-developer | — | DB §4.8, §4.10, BR-006/007/038..040/051 | Migrates on PostgreSQL 18; RLS test: a parent of child A cannot read child B even with a guessed ID |
| S5-T02 | Sprint 4 follow-ups: (a) RA-4-05 one helper for "now as the database stores it", used by jobs and audit; (b) RA-4-03 decision on audit time between API pods (ADR-006 note); (c) RA-4-01 review checklist item "each new query has its index"; (d) synthetic **parents** with logins (one per student family, shared password) and published results for the synthetic schools | backend-developer + qa-engineer | S5-T01 (d) | RA-4-01/03/05, TEST-PLAN §8 | Helper used everywhere; checklist updated; generator tests; CI loads parents |
| S5-T03 | **PDF spike and ADR-009 (Khmer in PDF; ADR-008 is CI/CD).** Khmer needs correct shaping (stacked consonants, vowel signs). Compare at least two ways on one report book page: (1) a Java HTML-to-PDF library with a Khmer font, (2) a headless browser renderer in the worker. Judge: correct Khmer (checked by a Khmer reader), time per page, memory, image size, licence | architect + adapter-builder | — | FR-RES-004, NFR-PERF, ADR-007 | ADR-009 written with sample PDFs; PM sees the samples |

### Part B — APIs

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S5-T04 | **Publish** (API-RES-04): director with `SCORE_APPROVE`; only when results are calculated and every subject has scores (`RESULTS_INCOMPLETE`); republishing after a correction needs `confirm=true` (`ALREADY_PUBLISHED`) and removes the old PDFs. Audited. **Teacher comment** (API-RES-07): homeroom teacher of the class only, before publishing (`RESULTS_PUBLISHED`) | backend-developer + security-auditor | S5-T01 | FR-RES-002/005, BR-038/040 | Integration tests for each rule (H2 + PostgreSQL) |
| S5-T05 | **Report book data** (API-RES-05/06): per student and result: scores per subject with max and coefficient, total, average, rank / class size, mention, absences of the period (from attendance), teacher comment, school and class. Staff with `RESULT_VIEW`; parents and students only **published**, only their own (BR-039/051). Cached in Redis once published, cleared on republish | backend-developer | S5-T04 | FR-RES-004, FR-PAR-002 | Tests: unpublished invisible to a parent (404, not 403), other child invisible; cache hit / clear |
| S5-T06 | **Report book PDF** (API-RES-08/09), using the ADR-009 choice: one student (made once, then from storage) and a whole class (job, one file); Khmer digits; download link valid 15 minutes (ADR-004 #8) | adapter-builder + backend-developer | S5-T03, S5-T05 | FR-RES-004 | PDF of a 45-student class within the job time limit; a Khmer reader confirms the text |
| S5-T07 | **Parent and student accounts and views**: API-STU-10 (create a parent login with a temporary password for a guardian; forced change at first login as for staff); student logins for **grades 10–12 only** (AMB-004); API-PAR-01..05 (my children, summary, attendance by month, report book, student "me") | backend-developer + security-auditor | S5-T01, S5-T05 | FR-PAR-002/003, BR-051, AMB-004 | Security tests: a parent never reaches staff endpoints or another family's data; student of grade 9 cannot get a login |
| S5-T08 | **Promotion** (API-CLS-09): preview (`dryRun`) per class: suggested result from the YEAR result (PROMOTED at ≥ 50 % of the maximum, a setting; PM 2026-12-09), staff can change each one; then a job sets `year_result` and creates next-year enrollments (promoted → next grade, repeat → same grade, `is_repeater`; last grade of the school level → GRADUATED). Also the YEAR rule: refuse a YEAR calculation until every semester has a locked test (`YEAR_NOT_READY`). Refused while any student has no year result (`PROMOTION_INCOMPLETE`). Past years are never changed (BR-006). Audited | backend-developer + qa-engineer | S5-T01 | FR-CLS-005, BR-006/007 | Tests: preview = result; idempotent re-run; repeaters; graduation; next year must exist |

### Part C — Screens

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S5-T09 | **Staff screens**: <ul><li>"Publish" on the director's results screen (with the incomplete list and the republish confirmation)</li><li>teacher comment field per student on the ranking list</li><li>report book view per student, "PDF" for one student and "PDF for the class" (job progress, download)</li><li>promotion screen: classes with preview, change a student's result, confirm</li></ul> | frontend-developer | S5-T04..S5-T08 | FR-RES-002/004/005, FR-CLS-005 | Component tests; Khmer / English |
| S5-T10 | **Parent and student home (phone-first)**: child switcher; summary (this month's absences, latest published result); attendance by month; report book list → report book view → PDF. Simple language, Khmer digits, large touch targets | frontend-developer | S5-T05, S5-T07 | FR-PAR-002/003, NFR-USE-03/05 | Component tests; E2E on Android |

### Part D — Load, QA

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S5-T11 | **Load** (early, RA-4-04): k6 "results day" — many parents open the summary and the report book just after publishing (cached path), plus a CI smoke; PDF job time for 100 classes and an extrapolation | qa-engineer | S5-T05, S5-T06 | NFR-PERF, TEST-PLAN §6 | Report in the sprint log; thresholds fail when no work is done |
| S5-T12 | **Known answers from a real sheet** (S4-T10, carried over) and **report book layout check** against an official report book | qa-engineer | PM inputs | EXT-001/002, FR-RES-001/004 | Test passes, or every difference is decided by the PM |
| S5-T13 | Sprint 5 QA: E2E "director publishes → parent logs in on Android → sees the report book (Khmer digits) → downloads the PDF; another family's child is not visible"; E2E promotion preview → confirm; coverage; independent review; security review of the parent access; 7-dimension self-evaluation; retro | qa-engineer + code-reviewer + security-auditor | All | TEST-PLAN §3–4 | Coverage ≥ 80 / 70; review findings fixed; score ≥ 90 or escalation |

## 2. Task DAG

```mermaid
flowchart LR
  T01[T01 publication, comments, PDFs, promotion, parent RLS] --> T04[T04 publish + comment]
  T01 --> T07[T07 parent / student accounts + views]
  T01 --> T08[T08 promotion]
  T01 --> T02d[T02d synthetic parents]
  T02abc[T02a-c Sprint 4 follow-ups]
  T03[T03 PDF spike + ADR-009] --> T06[T06 report book PDF]
  T04 --> T05[T05 report book data + cache]
  T05 --> T06
  T05 --> T07
  T04 & T05 & T06 & T08 --> T09[T09 staff screens]
  T05 & T07 --> T10[T10 parent / student home]
  T05 & T06 --> T11[T11 load]
  T12[T12 known answers, layout]
  T02abc & T09 & T10 & T11 & T12 --> T13[T13 Sprint QA]
```

## 3. Design notes

- **Parents are the largest user group** (millions, NFR-SCALE). Everything a parent opens after publishing is read-only and the same for every visit, so it is cached (Redis) at publish time and cleared on republish. The database is read once per student, not once per visit.
- **"Not published" looks like "not there".** A parent asking for an unpublished result or another family's child gets `404`, never `403`, so IDs cannot be probed (BR-039/051).
- **Two guards for parent data**: the service checks the guardian link, and RLS allows a parent session only the rows of their own children.
- **PDF work never runs in a request or a transaction** (RA-3-02). One student's PDF is made once and kept in storage; a class PDF is a job.
- **Khmer in PDF is the main technical risk.** Many PDF libraries do not shape Khmer correctly. The spike (T03) decides before any PDF code is written.
- **Promotion is a preview first.** Nothing changes until the director confirms; the job is idempotent and never edits a past year (BR-006).

## 4. Needed From the PM in Sprint 5

- [x] Agreement on this task list and the Sprint 4 gate — 2026-12-09.
- [x] YEAR results when a semester has no tests — refuse until ready (2026-12-09).
- [x] Promotion rule — suggest PROMOTED at YEAR average ≥ 50 %; GRADUATED when leaving the school level (2026-12-09).
- [ ] **A sample official report book** (anonymized), to copy its layout and wording.
- [ ] Carried over: one official filled score sheet, EXT-001 curriculum values, EXT-002 mention bands, test periods for 2026-2027.
