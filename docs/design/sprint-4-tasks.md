# Sprint 4 Task List — Scores and Ranking

> **Sprint**: 4 (weeks 11–12) · **Plan**: [DEV-PLAN §4.2](DEV-PLAN.md) — E6
> **Goal**: a teacher enters a subject's scores for a class on one sheet; the director sees which subjects are complete, **locks the test period for the school**, calculates results, and sees the **class ranking list** (average, rank / class size with ties 1, 2, 2, 4, mention). The calculation is proven by **known-answer tests**.
> **Requirements**: FR-SCO-001..005 · FR-RES-001, FR-RES-003 · BR-030..037 · AMB-002 (lock per school) · AMB-003 (ties) · NFR-PERF-02/03/05 · NFR-SCALE-05 · UC-005 steps 1–5
> **Status**: **AGREED** (PM, 2026-12-08 — "start Part A")
> **PM decisions (2026-12-08)**:
> - **Absent from a test** counts as **0** in that subject (the subject stays in the average). This is a setting.
> - **Average** is shown in points as on the official sheets: Σ(score × coefficient) ÷ Σ(coefficients). The mention uses the same value as a percentage of the maximum: Σ(score × coefficient) ÷ Σ(max × coefficient) × 100.
> - **Precision**: scores have at most **2 decimals**. Averages are rounded to **2 decimals, half up, before ranking**, so equal rounded averages tie (1, 2, 2, 4).
> - **Ranked students**: every student active in the class for the period. Class size = the number ranked.
>
> **Carried over from Sprint 3**:
> - RA-3-01: build check that stops `LocalDate.now()` from using the server date.
> - RA-3-02 and RA-3-07: review checklist items "no slow work inside a transaction" and "security counters in one SQL statement".
>
> **Not in Sprint 4 (DEV-PLAN)**:
> - Publishing, parent view, report book and PDF, homeroom comments (FR-RES-002/004/005, BR-038..040) → Sprint 5.
> - "Results ready" Telegram → Sprint 6.
> - National exam results (FR-RES-006, BR-041) → Sprint 7.

---

## 1. Tasks

### Part A — Data model, rules as settings, Sprint 3 follow-ups

| ID | Task | Owner (agent) | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S4-T01 | Flyway (from **V70**): **per-school period lock** `assessment_period_locks` (period, school, locked at / by); the old nationwide `assessment_periods.is_locked` becomes unused. **`scores`**: one row per student, subject and period; `score` numeric(6,2) or absent, never both; partitioned by academic year; RLS per school. **`student_results`**: type PERIOD / SEMESTER / YEAR, total, average, average %, rank, class size, mention; partitioned and RLS. Result settings in `system_settings`: absent = 0, tie rule, decimals 2, semester / year weights. Extend `ensure_*_partitions`; H2 copy | data-model-designer → backend-developer | — | DB §4.10, BR-031..036, NFR-SCALE-04 | Migrates on PostgreSQL 18; year partitions; RLS test through the app role; H2 tests pass |
| S4-T02 | Sprint 3 follow-ups: (a) RA-3-01, a build test failing on `LocalDate.now(…)` outside `SchoolTime`; (b) RA-3-02 / RA-3-07 added to the review checklist; (c) synthetic **scores** for the synthetic schools (one month's test plus a semester exam, ~5 % absent) | backend-developer + qa-engineer | S4-T01 (c) | RA-3-01/02/07, TEST-PLAN §8 | Build test fails on a planted `LocalDate.now()`; generator tests; loads in CI |

### Part B — Score and result APIs

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S4-T03 | **Score sheet**: API-SCO-01 (every active student, current score / absent, max score, locked flag, `version`) and API-SCO-02 (PUT the whole sheet in one transaction, Idempotency-Key, `version`). Rules (error code in brackets): <ul><li>0 ≤ score ≤ max for the class's grade and track (`SCORE_OUT_OF_RANGE`, per row)</li><li>at most 2 decimals (`SCORE_TOO_MANY_DECIMALS`)</li><li>a score or absent, not both (`SCORE_WITH_ABSENT`)</li><li>subject in the class's curriculum (`SUBJECT_NOT_IN_CURRICULUM`)</li><li>period in the class's year (`PERIOD_WRONG_YEAR`)</li><li>not locked for the school (`PERIOD_LOCKED`)</li><li>teacher assigned to this class and subject (BR-032); a director with `SCORE_APPROVE` may also enter</li><li>only students of the class</li></ul>Corrections are audited (before / after). Also API-SCO-03 (completion overview: subjects × students, complete / missing) and API-SCO-04 (a student's scores for a year) | backend-developer + security-auditor | S4-T01 | FR-SCO-001/002/005, BR-031..033, API A.9 | Integration tests for every rule (H2 + PostgreSQL); save p95 ≤ 300 ms locally |
| S4-T04 | **Lock / unlock per school**: API-CAL-06/07 at `/schools/{schoolId}/assessment-periods/{id}/lock` / `unlock`. Director of the school (`SCORE_APPROVE`); unlock needs a reason; both audited; the sheet becomes read-only; the period list shows the lock state **of the user's school** (today `CalendarService` returns the national `is_locked` flag) | backend-developer | S4-T01 | FR-SCO-004, BR-034, AMB-002 | Tests: lock blocks saves, unlock with reason, another school unaffected, audit rows |
| S4-T05 | **Result calculation**, in three parts: <ol><li>A **pure calculation module** (`BigDecimal`, no database): the period average uses coefficients (only subjects counted in the average) and treats absent as 0. Average = Σ(score×coef) ÷ Σ(coef); % = Σ(score×coef) ÷ Σ(max×coef) × 100. Semester = (average of the semester's monthly tests + exam) ÷ 2; year = (S1 + S2) ÷ 2. Round half up to 2 decimals, then rank with ties 1, 2, 2, 4. The mention comes from the level's bands.</li><li>A **job** per class or school: API-RES-01/02, one Redis lock per school, `CALCULATION_IN_PROGRESS`. Writes `student_results` idempotently (`recordResult`).</li><li>The **class ranking list**: API-RES-03.</li></ol>A PERIOD can be calculated only when it is locked for the school; a SEMESTER only when all its periods are locked | backend-developer + qa-engineer | S4-T01, S4-T04 | FR-RES-001/003, BR-035..037, AMB-003, NFR-PERF-05 | **Known-answer unit tests** (ties 1, 2, 2, 4, absent = 0, coefficients, a subject not counted, rounding at .005, semester / year formulas, band edges); job tests; calculation of one school ≤ 5 s locally |

### Part C — Screens

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S4-T06 | **Teacher score entry**, phone-first and good on a desktop: "My classes" → class → period → subject. One row per student with a number field (numeric keyboard), an "absent" toggle and the max shown (Khmer digits in Khmer). Errors appear on their own rows; "complete x / y"; sticky Save with the same retry and Idempotency-Key as attendance. Read-only with a banner when locked | frontend-developer | S4-T03 | FR-SCO-001, NFR-USE-05 | Component tests; E2E on Android: 40 students entered and saved |
| S4-T07 | **Director screens**: <ul><li>completion overview per class (subjects × complete / missing)</li><li>lock / unlock (unlock asks for a reason)</li><li>"Calculate results" with job progress</li><li>class ranking list: rank / class size, total, average, mention; Khmer digits; printable</li></ul> | frontend-developer | S4-T04, S4-T05 | FR-SCO-004/005, FR-RES-003 | Component tests; Khmer / English |
| S4-T08 | **Excel score import** (FR-SCO-003, Should): template per class, period and subject (students listed); import job with the same checks as API-SCO-02; error report file | backend-developer + frontend-developer | S4-T03 | FR-SCO-003, API-SCO-05 | Import tests (valid, out of range, unknown student, locked); the template round-trips |

### Part D — Load, QA

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S4-T09 | **Load**: <ul><li>k6 "month-end score entry" (open a sheet + save) at a scaled-down rate, plus a CI smoke</li><li>calculation time for 100 synthetic schools on this PC</li><li>an extrapolation to 10,000 schools (≤ 2 h, NFR-PERF-05)</li></ul> | qa-engineer | S4-T03, S4-T05, S4-T02c | NFR-PERF-02/03/05, TEST-PLAN §6 | Report in the sprint log; CI smoke has thresholds that fail when no work is done |
| S4-T10 | **Known answers from a real sheet**: rebuild one official (anonymized) filled score sheet from the PM (subjects, max scores, coefficients, scores, averages, ranks) as a test. The system must give the same averages, ranks and mentions | qa-engineer | S4-T05 | EXT-001/002, FR-RES-001 | Test passes, or every difference is explained and decided by the PM |
| S4-T11 | Sprint 4 QA: E2E "teacher enters scores (Android) → director sees complete → locks → calculates → ranking list shows ties"; coverage; independent review; 7-dimension self-evaluation; retro | qa-engineer + code-reviewer | All | TEST-PLAN §3–4 | Coverage ≥ 80 / 70; review findings fixed; score ≥ 90 or escalation |

## 2. Task DAG

```mermaid
flowchart LR
  T01[T01 scores, results, per-school lock tables] --> T03[T03 score sheet API]
  T01 --> T04[T04 lock / unlock]
  T01 --> T02c[T02c synthetic scores]
  T02ab[T02a/b Sprint 3 follow-ups]
  T01 & T04 --> T05[T05 calculation + ranking]
  T03 --> T06[T06 teacher score screen]
  T04 & T05 --> T07[T07 director screens]
  T03 --> T08[T08 Excel import]
  T03 & T05 & T02c --> T09[T09 load]
  T05 --> T10[T10 known answers from a real sheet]
  T02ab & T06 & T07 & T08 & T09 & T10 --> T11[T11 Sprint QA]
```

## 3. Design notes

- **Lock per school, not per period.** `assessment_periods` are national (one "December test" per year). Whether a period is locked depends on the school (AMB-002), so locks get their own table. The old nationwide flag stays unused and is dropped later.
- **Scores are the largest table** (~300 million rows a year at national scale). They are partitioned by academic year like attendance, with indexes for "one class, period and subject". They are never cached while teachers enter them (NFR-SCALE-05).
- **A pure calculation core.** All arithmetic sits in one module without the database, using `BigDecimal` with an explicit rounding mode (`HALF_UP`, 2 decimals) and never `double`. The known-answer tests aim at this module. The job only loads data, calls it, and writes the result.
- **Ranking**:
  - sort by the rounded average, from high to low
  - equal values share a rank, and the next rank is skipped (1, 2, 2, 4)
  - class size = the number of students ranked
  - the tie rule is a setting (AMB-003)
- **Who is "active" in a period**: enrolled in the class and not left before the period ends. A monthly test ends at the end of its month; a semester exam ends at the end of the semester.
- **No connection held during slow work** (RA-3-02). The calculation job reads one class at a time, calculates without a transaction, and writes in a short one. One Redis lock per school prevents two calculations at once.
- **Calculate only after lock.** Results then always match scores that can no longer change. A correction follows unlock → fix → lock → recalculate (UC-005 A-2).

## 4. Needed From the PM in Sprint 4

- [ ] **One official filled score sheet** (anonymized): subjects, max scores, coefficients, scores, averages, ranks, mentions. It becomes the known-answer test (S4-T10).
- [ ] **Curriculum values for the pilot grades** (EXT-001): subjects with max score and coefficient per grade and track. If not ready, the synthetic values are used.
- [ ] **Mention bands per level** (EXT-002): 0–100 % with no gaps.
- [ ] **Test periods for 2026-2027**: which monthly tests are in each semester.
