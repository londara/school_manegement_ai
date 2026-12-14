# Code Review Report: Release 1, re-review of the fixes (Quality phase round 2, before G3)

> **Author**: code-reviewer agent (independent static review)
> **Date**: 2026-12-14
> **Scope**: the fixes after the first release review, `git diff a9dbbf6..f3f7835 -- src .github tools security/prod-gate-checklist.md` (commits 989f1eb, 6c0416c, 8f03bcd, 094ba97, f3f7835). The code as it is at `f3f7835` on branch `dev`.
> **Verdict**: **CONDITIONAL APPROVE**. The CVSS 8.8 escalation (CR-01 / SEC-01) is closed, and no open finding is at CVSS 7.0 or above. But one fix opened a new hole (N-01: the refresh grace brings back sessions that were logged out), and CR-01 is only partly closed (N-02: equal-rank and cross-school takeover). Both are MAJOR and should be fixed before G3. Both are small.

---

## 1. Scope

- Method: static reading only. Nothing was built and no tests were run (CI covers them, and a build is running). The one exception is `node tools/check-javadoc-korean.mjs`, a read-only scan. It reports 0 findings.
- For each finding, the original text in `reviews/code-review-release-1.md`, `security/audit-release-1.md` §9, `reviews/cross-validation-1.md` and `qa/test-report-release-1.md` was read first. Then the fix and its test were read. Commit messages were not taken as proof.
- Areas read in depth: `SessionService`, `SessionRepository`, `UserAdminService`, `IdempotencyFilter`, `ExcelSheets`, `JobRepository`, `JobWorker`, `JobContext`, `ResultService`, `PublicationService`, `ReportBookService`, `ScoreService.writeImport`, `TransferService`, `ClassService.move`, `GlobalExceptionHandler`, `ChromiumPdfRenderer`, `AuditChainJob`, `NightlyRefreshScheduler`, `ReportRefreshJob`, `ReportExportJob`, `FamilyAccountService`, `NotificationRepository`, `TelegramLinkService`. Also migrations V83 and V84 and their H2 copies, the Helm `network.yaml` and `values.yaml`, the CI workflows, and the frontend files `login-form.tsx`, `auth-frame.tsx`, `table.tsx`, `globals.css`, `app-shell.tsx`, `menu.ts` and the new E2E accessibility specs.
- Items knowingly left open by design are not re-graded: SEC-04 rest, SEC-05, KM-1, H-1..H-5, MN-10, the lockout part of SEC-10, CX-3-04, NT-01/03/04 and the full-size load runs.

## 2. Quality dimensions (code-reviewer view)

| Dimension | Score (0–100) | Comment |
|---|---|---|
| Naming | 90 | Unchanged. New names are clear (`requireNotOutranked`, `isLastAttempt`, `lockToken`, `Snapshot`, `XlsxReport`) |
| Readability (Javadoc) | 89 | Every public declaration now has a Korean line, and CI enforces it. The reason for each fix sits next to the code. `ResultService.calculate` and `run` grew longer |
| Module cohesion | 88 | Unchanged. `AuditChainJob` is a clean new unit |
| Coupling | 85 | `PublicationService` now reads `ResultService.calculating`, a package-private helper. The lock token is built in two places (SQL and Java) |
| Thread safety | 80 | Calculation lock, job lock token and class move are better. But the refresh grace ignores whether the family was revoked (N-01), and `release()` is get-then-delete (N-07) |
| Transaction integrity | 88 | REPEATABLE READ snapshot with the read time as `calculated_at`, conditional updates in class move and the import overlay, and the student row lock on transfer cancel and reject are all correct |
| Exception handling | 88 | Lost unique-key races are now 409, and the DB message is not logged. Decode failures are counted. Business errors in the calculation job release the lock correctly |
| Testability | 89 | A test per fix in most cases. Missing tests: concurrent refresh, refresh after logout within the grace, MN-01 rollback and retry, CX-4-01, equal-rank management |

**Average: 87.3**

## 3. Status of the findings from round 1

Status values: **Fixed**, **Partly fixed**, **Not fixed**, **New problem** (the fix works for the case reported but introduced a new defect).

| ID | Status | Evidence (fix / test) | Note |
|---|---|---|---|
| CR-01 / SEC-01 | **Partly fixed** | `src/backend/src/main/java/kh/sms/auth/application/UserAdminService.java:533-543` (`requireNotOutranked`), called from `update`, `assignRole`, `removeRole`, `resetPassword`, `unlock`, `logoutEverywhere`. Test `UserAdminIntegrationTest.aLowerRoleCannotManageAHigherRankedUser` (clerk → director for all six actions; director → district officer who also teaches) | The reported escalation (lower rank → higher rank) is closed, and the CVSS 8.8 block is lifted. Not done: the audit's fix point 1 (refuse **equal** rank for reset and disable) and point 2 (refuse when **any** of the target's roles is outside the caller's scope). The check is `targetRank > callerRank` (`:540`), and `requireVisible` (`:545`) still passes on one in-scope role. See N-02 |
| MJ-01 | **New problem** | `src/backend/src/main/java/kh/sms/auth/application/SessionService.java:61, 127-153`; `SessionRepository.java:127-130`. Test `AuthFlowIntegrationTest` (same token again within 30 s works; after 60 s the family is revoked) | The lost-response and two-tab logouts are fixed. But the grace path does not check that the family is still live, so a token rotated in the last 30 s brings back a session after logout, "log out everywhere", password reset or password change (N-01). The row is still not locked, and the result of `revoke` is ignored (`:152`). This is acceptable only because the grace now allows both successors on purpose. No concurrent test |
| MJ-02 | **Fixed** | `src/backend/src/main/java/kh/sms/shared/web/IdempotencyFilter.java:57, 119-125, 145-146`; `ErrorCode.REQUEST_ALREADY_DONE`; messages in three languages. Test `UserAdminIntegrationTest` (the store holds no password and no body; a repeat gets 409; a normal answer is still replayed) | Covers every answer with `temporaryPassword` (users, staff, parent and student logins). Leftover (LOW): the TTL is still 24 h (`:54`), so other answers with phone or email still sit in Redis for a day |
| MJ-03 | **Fixed** | `src/backend/src/main/java/kh/sms/jobs/ExcelSheets.java:293-307`. Test `ExcelSheetsTest` (formats `0`, `0.0`, `#,##0`, `0.00`, leading-zero codes) | The stored number now wins over a rounding format. Dates are handled earlier (`:287-289`). The fallback has a side effect on percent cells (N-03) |
| MN-01 | **Fixed** | `src/backend/src/main/java/kh/sms/scores/application/ResultService.java:307-318` (key dropped in `afterCompletion` unless committed), `:416-437` (released only on a final outcome); `JobContext.isLastAttempt` | Matches the retry rules of `JobWorker` (busy is retried, other business errors end the job). No test for the rollback path or for "not released during a retry" |
| MN-02 | **Fixed** | `src/backend/src/main/java/kh/sms/scores/application/PublicationService.java:107-110`; `ResultService.calculating`. Test `ResultApiIntegrationTest` (publish refused while a calculation waits) | A check-then-act window of milliseconds remains between the Redis read and the commit. Acceptable |
| MN-03 | **Fixed** | `ResultService.java:212-215` (read-only REPEATABLE READ), `:457-475` (lock check and data in one snapshot), `:702-709` (`calculated_at` = the snapshot time). Test `aPeriodUnlockedBeforeTheJobRunsStopsTheCalculation` | A whole-school run skips an unlocked class and lists it in `summary.unlocked`, but the screen does not show that list (N-04) |
| MN-04 | **Fixed** | `src/backend/src/main/resources/db/migration/V83__score_decimals_fixed.sql` (and the H2 copy): `score_decimals` is forced to 2 by a check constraint | Matches the PM decision of 2026-12-08 (2 decimals). The screens and the PDF print 2 decimals, which now always matches the stored value. No test sets another value, so the constraint breaks nothing |
| MN-05 | **Fixed** | `src/backend/src/main/java/kh/sms/transfer/application/TransferService.java:668` (student row locked in `decide`); `GlobalExceptionHandler.java:179-186` (`DuplicateKeyException` → 409 `VERSION_CONFLICT`, DB text not logged). Test `ErrorHandlingIntegrationTest.aLostUniqueKeyRaceIsAConflictNotAServerError` | `publish` was not changed to `on conflict do nothing`, but the handler turns that race into a 409 as well |
| MN-06 | **Fixed** | `src/backend/src/main/java/kh/sms/scores/application/ReportBookService.java:416-427`. Test in `ResultApiIntegrationTest` (newer unpublished result in a second class; the parent opens the published one) | |
| MN-07 | **Fixed** | Korean lines added. `tools/check-javadoc-korean.mjs` runs in `.github/workflows/ci.yml:63-68`. A local run reports 0 findings | |
| MN-08 | **Fixed** | `src/backend/src/main/java/kh/sms/report/application/ReportRefreshJob.java:139-179, 278-292`; `V84__report_refresh_unreadable.sql` (and the H2 copy). Test in `ReportIntegrationTest` (corrupt value → run FAILED, count 1) | Notes (LOW, N-06): there is no threshold, so one corrupt value fails every nightly run until it is repaired. And the summary rows are still overwritten with the lower counts while the run is marked FAILED |
| MN-09 / CX-2-02 | **Fixed** | `TransferService.java:383-405` (date inside the receiving year; with no date, `max(today, year start)`). Test `aClassOfNextYearStartsTheStudentOnTheFirstDayOfThatYear` | |
| SEC-02 | **Fixed** | `src/frontend/src/app/login/login-form.tsx:27-40` (control characters and backslash refused; the path is resolved with `URL` and the origin is compared). Tests in `login-form.test.tsx` (TAB, LF, CR, NUL, space, `%09`) | |
| SEC-03 | **Partly fixed** | `src/backend/src/main/java/kh/sms/shared/pdf/ChromiumPdfRenderer.java:80, 103-125` (clean environment), test `ChromiumPdfRendererTest`; `src/infra/helm/school-sms/templates/network.yaml:65-97` and `values.yaml:64-70` (worker egress: DNS, in-namespace data ports, HTTPS outside private ranges and metadata) | Done: audit fix steps 1 and 3. Not done: step 2 (the worker still gets `APP_SECURITY_JWT_PRIVATE_KEY` and the bootstrap-admin variables, `templates/_helpers.tpl:41, 59`), step 4 (`--blink-settings=scriptEnabled=false`), step 5 (`pdfNoSandbox: true` is still the default, `values.yaml:118`). While Chromium runs without a sandbox as the same user, a compromised renderer can still read the JVM's environment from `/proc/<parent pid>/environ`, so the clean environment helps only together with the sandbox. HTTPS egress is open to any public host, because a NetworkPolicy cannot name `api.telegram.org` |
| SEC-04 (b) | **Fixed** | `.github/workflows/security.yml:9`, `codeql.yml:7`: `dev` added to the push triggers | The rest of SEC-04 is open by design |
| SEC-06 | **Partly fixed** | `src/backend/src/main/java/kh/sms/audit/AuditChainJob.java` (nightly `AUDIT_CHAIN_CHECK`, metric `sms.audit.chain.broken`), queued by `NightlyRefreshScheduler.java:121-124`. Tests in `AuditServiceTest` and `ReportIntegrationTest` | Verification now runs. Not done: the audit's anchor outside the database. So a day deleted completely for one school, or a recomputed chain, is not detected. The job only checks schools that have records that day (`AuditChainJob.java:107-110`). The alert rule is only a checklist item (`security/prod-gate-checklist.md` item 10), not in the repository |
| SEC-07 | **Fixed** | `logServerErrorDetail=false` in `src/infra/helm/school-sms/values.yaml:22, 24`, `application.yml`, `application-local.yml` and the CI E2E backend. The new duplicate-key handler does not log the DB message | Production still depends on operators keeping the flag if they override `DB_URL` (checklist item 6) |
| SEC-08 | **Fixed** | `src/backend/src/main/java/kh/sms/communication/application/TelegramLinkService.java:257-261` (counter `sms.telegram.link.paused`). Test in `TelegramLinkIntegrationTest` | The alert rule is a checklist item (item 11). The per-code limit was not added, which the audit allowed |
| SEC-10 | **Partly fixed (by design)** | `src/backend/src/main/java/kh/sms/people/application/FamilyAccountService.java:44-46, 109-111, 150-152, 254-268` (5 random characters, about 24 million choices). Tests in `PostgresApiIntegrationTest` and `StudentApiIntegrationTest` | The hard lockout is unchanged (open by design). Usernames chosen by staff are not affected |
| CX-2-01 | **Fixed** | `src/backend/src/main/java/kh/sms/scores/application/ScoreService.java:446-460` (the file's rows laid over the sheet as read in the write transaction); `ScoreImportService.java:236`. Test `aScoreSavedDuringTheImportIsKept` | The file still wins for a student it names, which is the intended rule |
| CX-3-01 | **Fixed** | `src/backend/src/main/java/kh/sms/jobs/JobRepository.java:149-151, 176-181`; `JobWorker.java:189-231`. Test `anOldAttemptCannotFinishTheJobOfTheNewOne` | Leftovers (NIT, N-08): `progress()` (`JobRepository.java:205-207`) is not tied to the token, so an old attempt still refreshes the new attempt's heartbeat. The token is built twice, in SQL (`cast(? as varchar(80))`) and in Java. A worker ID longer than 80 characters would be cut in SQL only, and then no outcome would ever match. Today the ID fits (pid + `@` + 63-character host + 9 = 80 at most) |
| CX-3-02 | **Fixed** | `src/backend/src/main/java/kh/sms/report/application/ReportExportJob.java:215-217, 249-270, 323-399`; `ReportService.exportDataAsOf`. Test `ReportExportXlsxTest` (150 schools, past the 100-row window, grand total) | Only one page and the running total are in memory. The finished file is still one `byte[]`, which is fine at this size. NIT: if the `XlsxReport` constructor throws, the workbook's temporary file is not disposed |
| CX-3-03 | **Fixed** | `src/backend/src/main/java/kh/sms/communication/notify/NotificationRepository.java:169`. Test `nothingIsSentToADisabledAccount` | |
| CX-4-01 | **Fixed** | `src/backend/src/main/java/kh/sms/classes/application/ClassService.java:510-518` (conditional update on the class and status read; 0 rows → 409) | No test was added |
| NT-02 | **Fixed** | `src/frontend/src/lib/menu.ts`, `app-shell.tsx`, `(app)/page.tsx`; `soon/[feature]` deleted; message keys removed. A search finds no `/soon`, `comingSoon` or `sprint` left | |
| QA C-2 | **Fixed (automated part)** | `src/frontend/e2e/a11y.ts`, `e2e/accessibility.spec.ts` (login, home, class list, school and district reports, attendance, score sheet, parent home) and `parents.spec.ts` (report book), all failing on serious or critical issues. Fixes: `globals.css:63-70` (contrast), `components/ui/table.tsx:6-35` (an overflowing table can take focus), `components/app/auth-frame.tsx:18-38` (`main` landmark and `h1`) | The manual keyboard and contrast check that C-2 also asks for is not in this diff. Only the light theme is checked; the dark theme colours (`globals.css:102, 105`) were not changed or tested. The focusable table container has no role or name (NIT) |

Summary: 21 Fixed, 4 Partly fixed (CR-01, SEC-03, SEC-06, SEC-10 by design), 1 New problem (MJ-01), 0 Not fixed.

## 4. New defects introduced by the fixes

Severity scale as in round 1: CRITICAL = blocks release, MAJOR = fix before G3, MINOR = fix in the Quality phase or log as accepted risk, NIT = backlog.

### 4.1 MAJOR

| ID | Location | Problem and failure scenario | Recommended fix |
|---|---|---|---|
| N-01 | `src/backend/src/main/java/kh/sms/auth/application/SessionService.java:127-153`; `SessionRepository.java:140-160` (`revokeFamily`, `revokeAllForUser` update only rows `where revoked_at is null`) | **The refresh grace brings back sessions that were revoked.** (CVSS 3.1 about 4.8, `AV:N/AC:H/PR:N/UI:N/S:U/C:L/I:L/A:N`; it needs a stolen refresh token.) A token that was rotated keeps `revoke_reason = 'ROTATED'` when the family is later revoked, because the later update skips rows that are already revoked. The grace branch looks only at its own row: `ROTATED` and less than 30 s old means a new session is issued. **Scenario 1:** a user refreshes, then logs out within 30 s. Anyone holding the previous token gets a fresh, live session. **Scenario 2:** an attacker with a stolen token refreshes every 25 s and keeps the previous token. The director clicks "log out everywhere", or resets the user's password, or the user changes it. The attacker's current token is now revoked, but the previous one is still `ROTATED` and inside the grace. The attacker gets a new session and carries on, as long as the account stays active. **Scenario 3:** the same revives a family just revoked as `REUSE_DETECTED`. So the fix of MJ-01 undoes logout-everywhere, password reset and reuse detection (TM-002) | In the grace branch, issue a token only if the family still has a live session: `exists (select 1 from user_sessions where family_id = ? and revoked_at is null)`. Better still, store `replaced_by` and require that successor to be unrevoked. Lock the row (`for update`) so two refreshes do not race. Add tests: logout, then the old token within 30 s → `SESSION_REVOKED`; `logout-all` and password reset → same |
| N-02 | `src/backend/src/main/java/kh/sms/auth/application/UserAdminService.java:540` (`targetRank > callerRank`), `:545-562` (`requireVisible`: one role in scope is enough) | **Residual of CR-01: equal-rank and cross-school takeover.** (CVSS 3.1 6.8, `AV:N/AC:H/PR:L/UI:N/S:U/C:H/I:H/A:H`.) The guard refuses only a target of *higher* rank. The security audit asked to also refuse equal rank for reset and disable, and to refuse a target with any role outside the caller's scope. Neither was done. **Scenario:** a school admin at X resets the password of a user who is school admin at Y and also holds any role at X. The clerk receives the temporary password and gains school-admin rights at Y. The same applies between two directors (a director of Y who also teaches at X). A lower-ranked target with roles at other schools (a teacher at X and Y) also gives the director of X the teacher's access at Y. During a 1–3 school pilot, staff shared between schools are likely. The test checks clerk → director and director → district officer only | Refuse `>=` for `resetPassword`, `update` with `active=false` (and phone or email), `unlock` and `logoutEverywhere`. Unless the caller's scope is nationwide, refuse when any of the target's school, district or province roles lies outside the caller's scope. Add tests: admin X → admin Y who also has a role at X → 403; director X → teacher who also teaches at Y → 403 for reset |

### 4.2 MINOR

| ID | Location | Problem and failure scenario | Recommended fix |
|---|---|---|---|
| N-03 | `src/backend/src/main/java/kh/sms/jobs/ExcelSheets.java:296-307` | **Percent-formatted score cells are imported as fractions with no error.** Before, a cell showing `75%` failed the number check, and the teacher saw an error. Now the fallback returns the stored number, `0.75`. Excel's default "automatic percent entry" stores 75 typed into a percent cell as 0.75. `0.75` passes the range check and the 2-decimal check, so a wrong score is saved, ranked and published. This is the same class of defect as MJ-03. Currency and scientific formats behave the same way | Use the stored number only when the shown text differs by grouping separators or rounding. When the format has `%` (or the shown text is not a plain number after removing separators), return the shown text so the row fails validation. Add a test with a `0%` cell |
| N-04 | `src/backend/src/main/java/kh/sms/scores/application/ResultService.java:487, 505`; `src/frontend/src/components/scores/period-actions.tsx:231-243` | A whole-school calculation skips classes whose period was unlocked meanwhile (MN-03) and lists them in `summary.unlocked`. The screen shows only `calculated`, `classes` and `incomplete`. The director sees "calculated 7 of 10 classes" with no reason for 3 of them. The job ends as SUCCEEDED | Show `summary.unlocked` the way `incomplete` is shown, with a message key in Khmer and English |

### 4.3 LOW / NIT

| ID | Location | Problem |
|---|---|---|
| N-05 | `src/infra/helm/school-sms/values.yaml:118`; `ChromiumPdfRenderer.java:142-144` | With `pdfNoSandbox: true` as the default, the clean environment can be bypassed through `/proc/<parent>/environ` (same user, readable). Turn the sandbox on where the node allows it, or record it as a PM risk acceptance together with SEC-03 |
| N-06 | `src/backend/src/main/java/kh/sms/report/application/ReportRefreshJob.java:166-179` | MN-08: one unreadable value fails every nightly run (no threshold), and the summary rows are still committed with the lower counts. Consider `PARTIAL` with a threshold, and keep the previous counts for an affected school |
| N-07 | `src/backend/src/main/java/kh/sms/scores/application/ResultService.java:735-740` | `release()` reads, then deletes, and also deletes when the value is `"queued"`. If the key expired (for example a job waiting more than 30 min in a long queue) and another calculation has just set `"queued"`, the old job deletes the new key. `LOCK_TTL` is never extended while a job waits or runs. Rare; use a compare-and-delete (Lua script) and refresh the TTL in `progress` |
| N-08 | `src/backend/src/main/java/kh/sms/jobs/JobRepository.java:178, 205-207` | CX-3-01 leftovers: the heartbeat is not tied to the lock token, and the token is built separately in SQL and in Java (see §3) |
| N-09 | `src/backend/src/main/java/kh/sms/shared/web/IdempotencyFilter.java:54` | The idempotency TTL is still 24 h for answers that carry phone numbers and emails (MJ-02 leftover). Shorten it to the client retry window |
| N-10 | `src/frontend/src/components/ui/table.tsx:30-35` | The focusable scroll container has no `role="region"` or `aria-label`, so screen readers announce an unnamed tab stop |

No new CRITICAL defect was found. The migrations are safe: V83 updates and constrains a one-row setting, V84 adds a column with a constant default (no table rewrite on PostgreSQL 11 or later), and the H2 copies are byte-for-byte the same as the PostgreSQL files.

## 5. Mandatory rule check (added and changed code)

| Rule | Result |
|---|---|
| `// source:` or `// req:` comment on every file | **PASS**: every added Java, TypeScript and spec file has `// req:` |
| Korean and English Javadoc | **PASS**: `tools/check-javadoc-korean.mjs` reports 0 findings, and CI runs it |
| No `double`/`float` for scores or results | **PASS**: `ExcelSheets` reads the cell's double only to turn it into a `BigDecimal` string, with no arithmetic |
| No PII in plain-text logs | **PASS**: the audit chain logs record IDs only. The duplicate-key handler does not log the DB message. `logServerErrorDetail=false` is set everywhere |
| No hard-coded secrets | **PASS** |
| No `System.out` / `System.err` / `printStackTrace` | **PASS** |
| Credentials not persisted in plain text | **PASS**: MJ-02 fixed |
| Directory write scopes | **PASS**: changes are in `src/`, `.github/`, `tools/`, `security/` |

## 6. 7-dimension re-score (same method and weights as round 1 §5)

The score below was set before looking at the Skill 05 re-evaluation in `reviews/verdict-release-1.md` §4 (85.05).

| Dimension | Weight | Round 1 (code-reviewer) | Skill 05 after round 1 | **Now (code-reviewer)** | Reason |
|---|---|---|---|---|---|
| Completeness | 20 % | 80 | 80 | **84** | MN-01..MN-09 (except MN-10), the CX findings and NT-02 are fixed. T01, the full-size runs, T08 and T13 are still carried over. Small new gap N-04 |
| Traceability | 15 % | 92 | 92 | **93** | Every fix cites its review ID in `// req:` and in the comment beside the code. The prod-gate checklist ties SEC IDs to operator checks |
| Security | 20 % | 70 | 84 | **78** | The 8.8 escalation is closed, and SEC-02, SEC-07, MJ-02 and CX-3-03 are fixed. But N-01 undoes logout-everywhere and password reset within a 30 s window, N-02 leaves a 6.8 lateral takeover, and SEC-03 and SEC-06 are only partly fixed. SEC-05 and SEC-10 (lockout) are still open |
| Performance | 10 % | 85 | 85 | **86** | The Excel export is streamed, and the snapshot reads are short. Still no full-size or national-scale run |
| Readability | 15 % | 87 | 87 | **87** | Clear reason comments. `ResultService` grew again |
| Standards | 10 % | 85 | 85 | **92** | 100 % Korean Javadoc with a CI gate; no credentials stored; L3 checklist written |
| Test coverage | 10 % | 85 | 88 | **88** | About 20 new tests, plus axe-core on 9 screens. Missing exactly where the new defects are: refresh after logout within the grace, concurrent refresh, equal-rank management, the MN-01 rollback and retry paths, CX-4-01 |
| **Weighted** | | **82.35** | **85.05** | **86.00** | |

Weighted: 0.20×84 + 0.15×93 + 0.20×78 + 0.10×86 + 0.15×87 + 0.10×92 + 0.10×88 = **86.00**.

> The total differs from the Skill 05 re-evaluation by 0.95 points, so the self-rationalisation rule is not triggered. The Security dimension differs by −6 (84 → 78), because the re-evaluation did not see N-01 and N-02. This is reported to the PM for information. The Skill 05 DoD target of 90 is not yet met.

## 7. Verdict and recommendations

| Item | Verdict |
|---|---|
| Release verdict | **CONDITIONAL APPROVE**. No open finding at CVSS 7.0 or above, and no REJECT rule is broken |
| Conditions to pass G3 | 1) Fix N-01: grace only while the family has a live session, with tests for logout, logout-all and password reset within 30 s. 2) Fix N-02: refuse equal rank and out-of-scope roles, with tests. 3) A short re-review of those two diffs |
| Should fix in the Quality phase | N-03 (percent cells), N-04 (show skipped classes). SEC-03 rest: either drop the JWT private key from the worker and enable the sandbox, or record a PM risk acceptance. SEC-06 anchor: same |
| Backlog | N-05..N-10; tests for MN-01 and CX-4-01; the manual keyboard and contrast check (C-2) and the dark theme |
| Ready for G3 after the two MAJOR fixes? | Yes. The round 1 fixes are otherwise correct and well tested. The calculation lock, snapshot reads, import overlay, job lock token and streamed export are sound designs |

Order of work (smallest first): N-01 → N-02 → N-04 → N-03 → the rest.

---

**Reviewer sign-off**

| Date | Agent | Note |
|---|---|---|
| 2026-12-14 | code-reviewer | Independent static re-review of the round 1 fixes (`a9dbbf6..f3f7835`); no build or test run |
| | (human review) | PM: SEC-03 rest and SEC-06 anchor (fix or accept); still MN-10, SEC-05, SEC-10 lockout |
