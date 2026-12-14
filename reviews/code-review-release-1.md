# Code Review Report: Release 1 (Quality phase, before G3)

> **Author**: code-reviewer agent (independent static review)
> **Date**: 2026-12-14
> **Scope**: the whole release on branch `dev` at `a9dbbf6` (backend, frontend, infra), Sprints 1–7
> **Verdict**: **REJECT**. One finding is CVSS 8.8 (CR-01), and Skill 05 blocks any defect at CVSS 7.0 or above. The fix is small (see §6). After it and the three MAJOR fixes, a re-review limited to those changes is enough.

---

## 1. Scope

- Backend: `src/backend/src/main/java/kh/sms/**`, about 33.6k lines, 53 Flyway migrations
- Frontend: `src/frontend/src/**`, about 19k lines (API client, session handling, score and ranking screens, login)
- Infra: read only for context (Helm, k6, testdata)
- Method: static reading only. Nothing was built or run, because another agent is building and the target directories would collide. Every finding below was checked against the code and, where tests exist, against them. Findings already fixed in Sprints 1–7 (SPRINT-*-LOG/RETRO) are not repeated. The open PM decision m-6 is not touched, and nothing new was found about it.
- Areas read in depth:
  - auth and security config: `SecurityConfig`, `SessionService`, `UserAdminService`, `PasswordResetService`, `AuthController`, `ApiRateLimitFilter`
  - results: `ResultCalculator`, `ResultService`, `PublicationService`, `PeriodLockService`, `ReportBookService`, `ReportBookPdfService`, `ReportBookHtml`
  - scores: `ScoreService` (save and write)
  - transfers: `TransferService`
  - attendance: `AttendanceService` (save and student range)
  - jobs and files: `JobWorker`, `JobRepository`, `FileService`, `FileLinks`, `FileController`, `ExcelSheets`
  - reports: `ReportRefreshJob`
  - family views: `FamilyService`
  - announcements: `AnnouncementFanoutJob`
  - shared code: `IdempotencyFilter`, `GlobalExceptionHandler`
  - frontend: `lib/api.ts`, `app-shell.tsx`, `login-form.tsx`, `next.config.ts`, the score and ranking components
- Key ADRs checked: ADR-004 (files and keys), ADR-006 (cookies and CSRF), ADR-007 (jobs and idempotency), ADR-009 (PDF), ADR-010 (Telegram), ADR-011 (cross-school transfer writes)

## 2. Quality dimensions (code-reviewer view)

| Dimension | Score (0–100) | Comment |
|---|---|---|
| Naming | 90 | Domain terms are used consistently (enrollment, period, publication). A few `Object[]` rows (`ReportBookService.build`, `FamilyService.children`) hide meaning behind indexes |
| Readability (Javadoc) | 87 | Korean and English Javadoc on about 97 % of public members, and the reasons for fixes sit next to the code. 35 public members and types are English only (MN-07). Some methods are long, such as `ResultService.write` and `TransferService.accept` |
| Module cohesion | 88 | Packages follow the domains. `ResultService` mixes the job, the ranking list and helpers that other services reuse |
| Coupling | 85 | `PublicationService` and `ReportBookService` reach into `ResultService` package-private helpers. Redis keys for family summaries are built in three places |
| Thread safety | 82 | No shared mutable state, and workers run on virtual threads with semaphores. But refresh-token rotation is not atomic (MJ-01), and the calculation lock key can leak (MN-01) |
| Transaction integrity | 84 | Short transactions, row locks and conditional updates are used well. Gaps: the cancel and reject restore path (MN-05), publishing during a calculation (MN-02), and the calculation's time stamp (MN-03) |
| Exception handling | 85 | RFC 9457 everywhere, and stack traces stay out of responses. Unique-key races still end as `500 INTERNAL_ERROR` because no handler maps `DataIntegrityViolationException` (MN-05). Decode failures in the report refresh are swallowed (MN-08) |
| Testability | 88 | Clock injection, a pure `ResultCalculator`, H2 plus PostgreSQL RLS tests and known-answer sheets. Missing tests: rank checks on password reset, refresh races, Excel number formats |

**Average: 86.1**

## 3. Findings

Severity scale used here: CRITICAL = blocks release, MAJOR = fix before G3, MINOR = fix in the Quality phase or log as accepted risk, NIT = backlog.

### 3.1 CRITICAL (blocks release)

| ID | Location | Problem and failure scenario | Recommended fix |
|---|---|---|---|
| CR-01 | `src/backend/.../auth/application/UserAdminService.java:391-405` (`resetPassword`); also `:296` (`update`, including `active=false`), `:413` (`unlock`), `:428` (`logoutEverywhere`); visibility rule at `:516` | **Privilege escalation, account takeover (CVSS 3.1 8.8, AV:N/AC:L/PR:L/UI:N/S:U/C:H/I:H/A:H).** BR-052 ("nobody acts on a role ranked above their own") is enforced only in `checkGrant` (assign or remove a role). `resetPassword`, `update`, `unlock` and `logoutEverywhere` only call `requireVisible`, which passes when the target holds *any* school role inside the caller's scope. `SCHOOL_ADMIN` (rank 40) has `USER_MANAGE` (seed `V51:68`). **Scenario:** a school clerk calls `POST /api/v1/users/{directorId}/reset-password` and receives the director's new temporary password in the response. They log in as the director (rank 50), set a password of their choice at the forced change, and can then lock periods, calculate and publish results, and read class S data. The same path works against a district, provincial or ministry officer, or the super admin, if that person also holds any school role at the clerk's school (likely during a 1–3 school pilot). `PATCH /users/{id}` with `active=false` lets the clerk disable the director. The only related test (`UserAdminIntegrationTest.adminsCannotChangeTheirOwnRolesOrPassword`) covers *self* reset only. The `users` table has no row-level security, so the database does not catch it | Add one `requireRankAtLeast(caller, target)` guard: the caller's highest rank must be at least the target's highest rank across **all** of the target's roles, using the same role catalog as `checkGrant`. Call it from `update`, `resetPassword`, `unlock`, `logoutEverywhere`, `assignRole` and `removeRole`. Add H2 tests: clerk → director gets 403 or 404 for reset, disable and unlock; director → officer who also has a school role gets 403 |

### 3.2 MAJOR (fix before G3)

| ID | Location | Problem and failure scenario | Recommended fix |
|---|---|---|---|
| MJ-01 | `src/backend/.../auth/application/SessionService.java:117-147`; `SessionRepository.java:126-129`; `src/frontend/src/lib/api.ts:71-86, 140-145` | **Refresh-token rotation logs users out on weak networks and can be forked.** (a) **Lost response.** On a weak mobile link (NFR-USE-03), the refresh request reaches the server and the token is rotated (`revoke(..., "ROTATED")`), but the response with the new cookie is lost. `api.ts` throws a network error, `withRetry` tries the save again, gets `TOKEN_EXPIRED`, and refreshes with the **old** cookie. The server sees a `ROTATED` token, calls `revokeFamily(..., "REUSE_DETECTED")` and bumps the permission version. The user is logged out on **every** device in the middle of a save. The same happens when two browser tabs refresh at the same moment, because `refreshing` only deduplicates within one tab. (b) **Fork.** `findByHash` does not lock the row, and the row count from `revoke` is ignored. Two concurrent refreshes with the same token both pass and both create a new valid session, so a stolen refresh token used at the same moment as the real one is not detected | In one transaction, select the session `for update`, and treat `revoke(...) == 0` as a reuse or conflict. Add a short grace window (for example 30–60 s): a `ROTATED` token presented again within the window returns the session that replaced it (store `replaced_by`) instead of revoking the whole family. Add an integration test for "same refresh token twice, concurrently and sequentially within the grace window" |
| MJ-02 | `src/backend/.../shared/web/IdempotencyFilter.java:110-121` (stored for 24 h, `:54`); callers `src/frontend/src/app/(app)/users/new/page.tsx:60`, `components/people/staff-form.tsx` | **Plaintext temporary passwords are kept in Redis for 24 h.** Every `< 500` response to a request with an `Idempotency-Key` is stored in Redis (Base64 only, which is not encryption) for 24 h. `POST /api/v1/users` (`UserAdminService.WithPassword`) and the staff create (`StaffService.Created`) return `temporaryPassword`, and both screens send a key. Temporary passwords stay valid for 72 h (`SecurityProperties:75`). **Scenario:** anyone with Redis read access (an operator, a Redis dump or backup, a misconfigured exporter) can read working credentials for every account created in the last day. The responses also include other personal data (phone numbers, emails) kept outside the encrypted columns (ADR-004). The `users/new` screen creates a new key per submit, so the replay gives it nothing in return for this exposure | Do not store bodies that carry secrets. Either keep only status and resource ID and replay a `303`/re-read, or let a controller opt out with a response attribute (`IdempotencyFilter.NO_STORE`) on credential-issuing endpoints, or encrypt stored bodies with the column key (`ColumnCrypto`). Shorten the TTL to the client retry window (minutes, not 24 h). Add a test that the stored value contains no `temporaryPassword` |
| MJ-03 | `src/backend/.../jobs/ExcelSheets.java:278-289` (`formatter.formatCellValue(cell)`); used by `ScoreImportService.java:206`, `NationalExamImportService.java:236`, `PriorEducationImportService.java:264` | **Excel imports silently round numbers to the cell's display format.** `DataFormatter.formatCellValue` returns the number *as displayed*. If a teacher (or Excel itself) formats the score column as `0` or `0.0`, a typed 7.5 is read as `"8"`, and 7.25 as `"7.3"`. Both pass the range and decimals checks in `ScoreService.check`, so a wrong score is saved and later ranked and published with no error and no warning. National exam totals and prior-year averages go through the same path. The tests build cells with General format only, so they cannot catch this | For `CellType.NUMERIC` (not a date), read the raw value: `NumberToTextConverter.toText(cell.getNumericCellValue())` or `new BigDecimal(NumberToTextConverter.toText(...))`, ignoring the display format. Add a test with a cell styled `0` holding 7.5 that must import as 7.5, or be refused as too many decimals |

### 3.3 MINOR (Quality phase, or record as accepted risk)

| ID | Location | Problem and failure scenario | Recommended fix |
|---|---|---|---|
| MN-01 | `src/backend/.../scores/application/ResultService.java:290-296, 384-396, 666-671` | The per-school Redis key is set inside the `@Transactional` start, before `jobs.enqueue` and before commit. If the enqueue or the commit fails, the key stays at `"queued"` for `LOCK_TTL` (30 min), and the director sees `CALCULATION_IN_PROGRESS` with no job running. Also, `release()` runs in `finally` even when `JobWorker` will retry. During the back-off a second calculation can start for the same school, and the two jobs then race on `delete`/`insert` of `student_results` (a unique error, then another retry) | Set the key in an `afterCommit` synchronization, or delete it in `afterCompletion(ROLLED_BACK)`. Release only on a final outcome, for example by letting the handler know `attempt == maxAttempts` or releasing on `JobFailure`/success only |
| MN-02 | `PublicationService.java:102-179` and `ResultService.java:276-288, 598-609` | Publishing does not check for a queued or running calculation. The "published, needs confirmation" check runs only when the calculation is queued. **Scenario:** the director queues a whole-school recalculation of unpublished results, then a colleague publishes class 7A. The job later reaches 7A, withdraws the publication with no confirmation and no audit entry ("recalculate published results" is only recorded at start), and families who already got "results ready" see the result disappear | In `publish`, refuse with `CALCULATION_IN_PROGRESS` while `results:calculating:{school}` exists, or let the job audit any withdrawal it makes that was not confirmed |
| MN-03 | `ResultService.java:412-432`; `student_results.calculated_at default now()` (`V70:100`); `PublicationService.java:112-118, 182-191` | The job checks the period lock only when queued, and `calculated_at` is the *write* time, not the time the scores were read. If a period is unlocked during a run, a score saved between the class's read and its write has `updated_at < calculated_at`. `changedSince` then misses it, and after re-locking, a result that does not match the saved scores can be published. The window is narrow but silent | Re-check `requireLocked` inside the class's read transaction (skip the class and report it if unlocked), and store the read time as `calculated_at` |
| MN-04 | `scores/application/ReportBookHtml.java:135-136`; `src/frontend/src/components/scores/ranking.tsx:96`, `report-book.tsx:56` | Result figures are shown with a hard-coded 2 decimals, while `ResultCalculator` rounds to the configurable `score_decimals`. With `score_decimals = 1`, the PDF and the screen print 7.50 where the stored value is 7.5; with 3, they round 7.125 to 7.13 while the stored rank used 7.125. The printed and stored figures then disagree | Pass the decimals setting into the report book DTO and the ranking response, and format with it. Or fix `score_decimals` to 2 with a check constraint, if the PM confirms 2 is final |
| MN-05 | `transfer/application/TransferService.java:640-672` (`decide`); `shared/error/GlobalExceptionHandler.java:178-182`; also `PublicationService.java:139-149` | Cancel and reject restore the old enrollment with `not exists (... ACTIVE)` but, unlike `accept` (code review m-1), they do not lock the student row. If school A re-enrolls the student at the same time, the restore fails on the partial unique index, and the user gets `500 INTERNAL_ERROR` (no handler maps `DataIntegrityViolationException`). The same happens for two first-time publishes of one class at once (insert then `single()`) | Lock `students` `for update` in `decide`, as `accept` does. Add a handler mapping `DuplicateKeyException` to `409 CONFLICT` (or `VERSION_CONFLICT`) so a lost race never shows as a server error. Use `insert ... on conflict do nothing returning id` in `publish` |
| MN-06 | `scores/application/ReportBookService.java:403-427` | For families, the report book picks "the latest result of that kind" by `calculated_at`. A student who changed class during the year has two results. If the old class's result is published and the new class's is not, `/me/children/{id}/results` lists the published one, but opening it returns `RESULT_NOT_PUBLISHED`, because the lookup takes the newer, unpublished row | For family access, filter `published_at is not null` before choosing the latest, or address the report book by `resultId` |
| MN-07 | 35 public members and types with English-only Javadoc. Types: `family/api/FamilyEtagConfig.java:17`, `shared/pdf/PdfRenderer.java:8`, `scores/domain/ResultCalculator.java:161`. Members: `jobs/ImportRows.java:76-163` (8 methods), `jobs/JobContext.java:33-53`, `jobs/JobFailure.java:51-66`, enums `ResultService.ResultType`, `ResultCalculator.TieRule`, `ReportExportJob.Report/Format`, `FileProperties.Store`, `VirusScanProperties.Mode`, `PromotionService.YearResult`, among others | The project standard (HARNESS-PROCESS-STANDARD §5.3) requires a Korean line plus an English line on public classes and methods. About 97 % comply. Most of the 35 are accessors and enums, so this is low risk but still a standards breach. Strictly read, this is a REJECT item for code-reviewer; it is graded MINOR here because the gaps are trivial accessors and the class-level rule is otherwise met | Add the Korean line. A CI check like the scan used for this review (public declarations whose Javadoc has no Hangul) would stop regressions |
| MN-08 | `report/application/ReportRefreshJob.java:268-279` | If decrypting a student's class S fields fails (wrong key ID after a key rotation, corrupt value), the student is silently counted as neither ID Poor nor disabled. Only one WARN line per student is logged, and the run summary does not show it. After a bad key rotation, national ID Poor counts could drop to zero with the run marked `SUCCEEDED` | Count decode failures per run, store them in `report_refresh_runs`, and mark the run `FAILED` or `PARTIAL` above a threshold |
| MN-09 | `transfer/application/TransferService.java:391, 399` | `accept` checks only that the class's year has not ended. When the receiving school accepts into **next** year's class before that year starts and leaves `enrolledOn` empty, the enrollment starts *today*, before the year's start date. The student then appears in the new class's attendance and score sheets for dates outside its year | Default `enrolledOn` to `max(today, year.start_date)`, and refuse an explicit date before the year starts |
| MN-10 | `auth/api/AuthController.java:46-47, 179` | Login is limited to 20 per minute **per IP** (per spec, API_REQUIREMENTS §6.5). Cambodian mobile carriers put many users behind shared carrier-grade NAT addresses, and a school's staff room shares one address. At national scale (parents logging in after a "results ready" message), unrelated users would be refused `RATE_LIMITED`. This is a design risk, not a code bug | Ask the PM to accept or adjust. For example, raise the per-IP limit and rely on the per-username limit plus a global failed-login limit, or count only *failed* logins per IP |

### 3.4 NIT (backlog)

| ID | Location | Problem |
|---|---|---|
| NT-01 | `scores/domain/ResultCalculator.java:54-55` | `record Settings(..., BigDecimal[] semesterWeights, BigDecimal[] yearWeights)`: arrays make the record mutable and break `equals`/`hashCode`/`toString`. Use two `BigDecimal` fields, or a `Weights` record |
| NT-02 | `src/frontend/src/lib/menu.ts:14`, `components/app/app-shell.tsx:68-72`, `app/(app)/soon/[feature]/page.tsx` | Dead code: no menu item sets `sprint`, and nothing links to `/soon/*` any more. Remove both before release |
| NT-03 | `transfer/application/TransferService.java:600-606` | The school search puts user text into `LIKE`/`ILIKE` without escaping `%` and `_`. This is harmless, but `_` matches any character |
| NT-04 | `scores/application/ResultService.java:653-660` | Fully qualified `org.springframework.transaction.support.*` names inline. The same after-commit pattern is written by hand in several services; a small helper `AfterCommit.run(Runnable)` would read better |

## 4. Mandatory rule check

| Rule | Result |
|---|---|
| `// source:` or `// req:` comment on every file | **PASS**: every non-`package-info` Java file has `// req:` |
| Korean and English Javadoc | **FAIL (minor)**: 35 of about 1,118 public declarations are English only (MN-07) |
| No `double`/`float` for scores or results (BigDecimal plus explicit `RoundingMode`) | **PASS**: `ResultCalculator` uses `BigDecimal` with `HALF_UP` and an explicit scale on every division. But see MJ-03: Excel cells are read as doubles formatted to text |
| No PII in plain-text logs | **PASS**: job logs carry IDs only; `FileService` logs the user ID and size; the refresh logs the student ID only |
| No hard-coded secrets | **PASS**: the file-link key and JWT keys come from properties (a throw-away key only with `generateIfMissing`). Gitleaks was not re-run in this review |
| No `System.out` / `System.err` / `printStackTrace` | **PASS**: none found |
| Credentials not persisted in plain text | **FAIL**: MJ-02 (temporary passwords in the Redis idempotency store) |
| Directory write scopes | **PASS**: nothing outside `src/` was changed by the release commits reviewed |

## 5. Check of the 7-dimension self-evaluation

The Sprint 7 self-score (SPRINT-7-RETRO §5) was compared with this independent score, which was set before looking at the self-score's details.

| Dimension | Weight | Leader (S7) | code-reviewer | Difference | Reason for this review's score |
|---|---|---|---|---|---|
| Completeness | 20 % | 80 | 80 | 0 | The features are in place end to end. T01, the full-size runs, the T08 form layout and T13 are still carried over, and MN-02/03/06/09 are correctness gaps at the edges |
| Traceability | 15 % | 95 | 92 | −3 | `// req:` is on every file and ID-to-code mapping is good. Some fixes cite review IDs (m-1, M-2) that only the sprint logs explain |
| Security | 20 % | 95 | 70 | **−25** | CR-01 (CVSS 8.8 escalation via password reset), MJ-01 (rotation not atomic, reuse logouts) and MJ-02 (credentials in Redis). CSRF, RLS, signed links and the reset-code limits are well done |
| Performance | 10 % | 90 | 85 | −5 | Summary tables, batched score writes, keyset paging and per-province fan-out are good. There is still no full-size run, and the per-IP login limit is a risk at national scale (MN-10) |
| Readability | 15 % | 90 | 87 | −3 | Clear bilingual comments that explain the reasons. Some long methods and `Object[]` row arrays |
| Standards | 10 % | 90 | 85 | −5 | 35 English-only Javadoc declarations, and plaintext credentials stored outside the encrypted columns |
| Test coverage | 10 % | 95 | 85 | −10 | 345 backend `@Test`s, 99 frontend test files and 10 E2E specs. But no test for rank on reset or disable, refresh races, or Excel display formats, which are exactly where the defects are |
| **Weighted** | | **90.25** | **82.35** | **−7.90** | |

Weighted: 0.20×80 + 0.15×92 + 0.20×70 + 0.10×85 + 0.15×87 + 0.10×85 + 0.10×85 = **82.35**.

> The total differs by less than 10 points, so the self-rationalisation rule is not triggered. However, the **Security dimension differs by 25 points**, because CR-01 was missed by seven sprints of reviews (the tests check *self* reset only). This is reported to the PM for information.

## 6. Verdict and recommendations

| Item | Verdict |
|---|---|
| Release verdict | **REJECT** (a CVSS 8.8 defect blocks under Skill 05) |
| Conditions to pass | 1) Fix CR-01 with tests (one guard, applied to six methods). 2) Fix MJ-01, MJ-02 and MJ-03 with tests. 3) A short re-review of those diffs |
| MINOR items | Fix MN-01, MN-02, MN-05 and MN-06 in the Quality phase (each is small). MN-03, MN-04, MN-08 and MN-09 can be fixed or recorded as accepted risk. MN-10 is a PM decision |
| Ready for G3 after the fixes? | Yes. The rest of the code is in good shape: transactions are short and explicit, row-level security backs the service checks, result arithmetic is exact and has known-answer tests, and large-scale paths (summaries, fan-out, batching) were designed for 10,000 schools |

Order of work (smallest first): CR-01 → MJ-03 → MJ-02 → MJ-01 → MN-05 → MN-01/MN-02 → the rest.

### What was checked and found sound (so it is not re-reviewed)

- CSRF double-submit registered by hand, with exceptions only for bearer clients and the Telegram webhook. Actuator is on an internal port with only health, info and prometheus exposed.
- Signed download links bound to file, user and expiry, with a constant-time compare. Report book files are shared only after the report book access check.
- Score sheet save: version check, batched diff writes, the database lock trigger mapped to `PERIOD_LOCKED`, and corrections audited.
- Attendance save: version check and the audit diff. Row-level security covers `attendance_records` (V68, V73).
- Password reset codes: hashed, attempt-limited with conditional updates, one live code per user, and the same answer for unknown users.
- `ResultCalculator`: exact BigDecimal arithmetic; rounding before ranking; the SKIP and DENSE tie rules; mention bands.
- `ReportRefreshJob` heartbeat every 30 s and per-school transactions. Closed schools are removed.
- Frontend: same-origin rewrites, a CSP without `unsafe-eval` in production, `safeNext` against open redirects, the query cache cleared on logout, and no `dangerouslySetInnerHTML`.

---

**Reviewer sign-off**

| Date | Agent | Note |
|---|---|---|
| 2026-12-14 | code-reviewer | Independent static review of Release 1; no build or test run |
| | (human review) | PM: decisions on MN-10, and on MN-04 if 2 decimals is final |
