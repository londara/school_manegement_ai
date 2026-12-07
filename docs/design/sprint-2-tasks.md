# Sprint 2 Task List — People, Classes, Jobs

> **Sprint**: 2 (weeks 7–8) · **Plan**: [DEV-PLAN §4.2](DEV-PLAN.md) — E2 rest, E3, E4
> **Goal**: a school imports 300 students from Excel, enrolls them in classes and assigns teachers; a teacher opens a home screen with their classes and subjects.
> **Requirements**: FR-ADM-004..007 · FR-STU-001..005, 008 · FR-CLS-001..004, 006 · FR-OPS-002
> **Status**: **AGREED** (PM, 2026-12-03 — "Start Part A")
> **PM decisions (2026-12-03)**: object storage **SeaweedFS** (ADR-002) · job queue **PostgreSQL** with `FOR UPDATE SKIP LOCKED` (ADR-007) · tracks apply to **grades 10–12** (EXT-003, stored as data)
> **Carried over from Sprint 1**: first CI run + branch protection, dev deploy, first E2E run (need GitHub / cluster), retro actions RA-1-01…06

---

## 1. Tasks

### Part A — Data model, jobs and files

| ID | Task | Owner (agent) | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S2-T01 | Flyway (from **V62**): staff + staff assignments, students (lifelong, `student_code` + `TMP-` IDs, sensitive columns), guardians + links, academic years / semesters / assessment periods, subjects / curriculum subjects / mention rules, classes / enrollments / teaching assignments, track rule per grade (10–12); RLS on school-owned tables; H2 mirror | data-model-designer → backend-developer | — | DB §4.5–4.8, FR-STU-001/008, BR-002/005/009 | Migrates empty PostgreSQL; H2 tests pass; RLS test on `sms_test` |
| S2-T02 | Jobs: PostgreSQL queue (`jobs`, SKIP LOCKED, progress, retries with back-off, dead status), worker loop in the `worker` profile, API-JOB-01; update ADR-007 | backend-developer | S2-T01 | FR-OPS-002, ADR-007 | Job runs, retries, fails cleanly; tests incl. two workers never take the same job |
| S2-T03 | Files: `FileStore` (S3 / SeaweedFS for servers, local folder on the PC), uploads (`.xlsx`, 10 MB, type check), short-lived download links, API-JOB-02/03; update ADR-002 | backend-developer | S2-T01 | API §9.21, NFR-SEC-INPUT | Upload → download works locally; S3 path tested |
| S2-T04 | Retro actions: CI check that a new migration number is above the highest one (RA-1-01); Flyway as a Helm pre-upgrade Job so app pods get only `sms_app` (RA-1-04) | qa-engineer + backend-developer | S2-T01 | ADR-008 #8 | CI fails on a lower number; chart renders the Job |

### Part B — School setup APIs

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S2-T05 | Academic calendar: years (exactly one current), semesters, assessment periods — API-CAL-01..05 | backend-developer | S2-T01 | FR-ADM-005, BR-064 | Integration tests; one current year enforced |
| S2-T06 | Curriculum: subjects, per year / grade / track max score + coefficient + report order, copy to next year, mention bands with 0–100 check — API-CUR-01..06 | backend-developer | S2-T01 | FR-ADM-006/007, BR-030/037 | `MENTION_BANDS_INVALID` tests; copy test |
| S2-T07 | Staff: records, school assignments with history, optional login — API-STF-01..06 | backend-developer | S2-T01 | FR-ADM-004 | Integration tests incl. history kept |

### Part C — Students and classes APIs

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S2-T08 | Students + guardians: create / edit (version), duplicate warning, temporary `TMP-` ID and later official ID, sensitive fields only with permission, search Khmer / Latin / code — API-STU-01, 03..09 | backend-developer + security-auditor | S2-T01 | FR-STU-001/002/004/005/008, BR-001/003/005/009/053 | Integration + security tests |
| S2-T09 | Excel import (job): template download, students + guardians + enrollments, all-or-nothing, row-by-row error report file — API-STU-12/13 (+ API-STF-07 staff import) | adapter-builder + backend-developer | S2-T02, S2-T03, S2-T08, S2-T10 | FR-STU-003 | 300-student file imports; one bad row → nothing imported + report |
| S2-T10 | Classes, enrollments (one ACTIVE per student, move, drop out with reason), teaching assignments, teacher home — API-CLS-01..08, 10..12 | backend-developer | S2-T01, S2-T05, S2-T06 | FR-CLS-001..004/006, BR-002/004 | `ALREADY_ENROLLED` test; teacher home test |

### Part D — Screens and QA

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S2-T11 | Setup screens: academic years, semesters, periods, subjects, curriculum per grade / track, mention bands | frontend-developer | S2-T05, S2-T06 | FR-ADM-005..007 | Component tests; Khmer / English |
| S2-T12 | Staff + students screens: lists with search, forms, guardians, temporary-ID list, sensitive fields hidden without permission, Excel import with progress and error report | frontend-developer | S2-T07..09 | FR-ADM-004, FR-STU-* | Component tests |
| S2-T13 | Classes screens: class list / form, enroll, move, drop out, teaching assignments; **teacher home** (phone-first) | frontend-developer | S2-T10 | FR-CLS-*, NFR-USE-03 | Component tests; works at phone width |
| S2-T14 | Synthetic data: add students, guardians, classes, enrollments (staging: 10,000 schools) | qa-engineer | S2-T01 | TEST-PLAN §8 | Loads in CI |
| S2-T15 | Sprint 2 QA: E2E "import 300 students → enroll → teacher home", coverage, 7-dimension self-evaluation, retro | qa-engineer | All | TEST-PLAN §3–4 | Coverage ≥ 80 / 70; score ≥ 90 or escalation |

## 2. Task DAG

```mermaid
flowchart LR
  T01[T01 migrations] --> T02[T02 jobs] & T03[T03 files] & T04[T04 retro actions]
  T01 --> T05[T05 calendar] & T06[T06 curriculum] & T07[T07 staff] & T08[T08 students]
  T05 & T06 --> T10[T10 classes + teacher home]
  T02 & T03 & T08 & T10 --> T09[T09 Excel import]
  T05 & T06 --> T11[T11 setup screens]
  T07 & T08 & T09 --> T12[T12 staff + student screens]
  T10 --> T13[T13 class screens + teacher home]
  T01 --> T14[T14 synthetic data]
  T11 & T12 & T13 & T14 --> T15[T15 Sprint QA]
```

## 3. Not in Sprint 2 (later sprints)

API-STU-02 student lookup across schools (S7 transfers) · API-STU-10 parent login + Telegram code (S6) · API-STU-11 history timeline (S7) · API-STU-14 photo (later) · API-CAL-06/07 period lock (S4 scores) · API-CLS-09 promotion (S5).

## 4. Needed From the PM in Sprint 2

- [ ] Sprint 1 carry-over: GitHub repository + first push, branch protection, dev cluster (`DEV_KUBECONFIG`).
- [ ] EXT-004 academic calendar (start month, semester dates, monthly tests) — the screens accept any dates, so this is data entry, not a blocker.
- [ ] An anonymised sample of a real school's student list (column names only) to shape the Excel template.
