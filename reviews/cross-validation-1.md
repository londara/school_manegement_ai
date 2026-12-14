# Cross-Validation Report — Release review 1 (Quality phase)

> **Date**: 2026-12-14 · **Code**: `dev` at `a9dbbf6` (before the review fixes)
> **Reviewer (other vendor)**: OpenAI Codex CLI 0.163.0, model `gpt-6-luna`, reasoning effort high. The PM approved sending the source on 2026-12-14.
> **Checked by**: Claude (Opus 5.5). Each Codex claim was checked against the code and its tests before it was accepted.

## 1. Overview

| Item | Value |
|---|---|
| What was sent | 36,613 lines in total: the committed backend source (`src/backend/src/main`, including all Flyway migrations), plus the frontend login and API client (`src/frontend/src/lib/api.ts`, `next.config.ts`, the login, change-password and forgot-password pages) |
| How | Four text bundles with line numbers, sent on standard input. Codex had no shell or file access and ran in an empty folder. The repo's synthetic data contains no secrets or real personal data, and a gitleaks-style scan of the bundles found nothing. |
| Why not a normal Codex run | Codex's Windows sandbox blocked every command, even listing files, in both `read-only` and `workspace-write` modes. The only way round it, `danger-full-access`, would have let Codex read files outside the repo, so it was not used. |
| Findings from Codex | 9 |
| Accepted | 7 (3 agreed as reported, 4 agreed with a lower severity) |
| Rejected (false positive) | 2 |

## 2. CVSS v3.1

Severity bands follow the CVSS v3.1 qualitative scale: ≥ 9.0 critical, 7.0–8.9 high (blocks G3), 4.0–6.9 medium, 0.1–3.9 low. Defects that are not security defects are rated HIGH, MEDIUM or LOW.

## 3. Findings

| ID | Codex rating | Finding | Location | Claude verdict | Status |
|---|---|---|---|---|---|
| CX-1-01 | 6.5 `AV:N/AC:L/PR:L/UI:N/S:U/C:H/I:N/A:N` | A family session could see the child's whole school through RLS | `V73__publication_parents_promotion.sql:94` | **False positive** | — |
| CX-2-01 | MEDIUM | A score import overwrites scores saved while the job runs | `ScoreImportService.java:182`, `ScoreService.writeImport` | Agreed, MEDIUM (data integrity) | **Fixed** |
| CX-2-02 | MEDIUM | Accepting a transfer allows a first day before the receiving school year | `TransferService.java:391` | Agreed, MEDIUM; same as code review MN-09 | Open (Q-05 round 2) |
| CX-3-01 | MEDIUM | A stuck job attempt claimed again by the same process can overwrite the new attempt's outcome | `JobWorker.java:74`, `JobRepository.java:289` | Agreed, MEDIUM | **Fixed** |
| CX-3-02 | MEDIUM | A national Excel export holds every school in memory | `ReportExportJob.java:209` | Agreed, MEDIUM. The PDF is capped at 300 schools; the Excel file has no cap. | Open (Q-05 round 2) |
| CX-3-03 | 4.3 `AV:N/AC:H/PR:N/UI:N/S:U/C:L/I:N/A:N` | Telegram messages are still sent after an account is disabled | `NotificationRepository.java:166` | Agreed, 4.3 | **Fixed** |
| CX-3-04 | LOW | A crash between "update seen" and "job queued" drops one Telegram update | `TelegramWebhookController.java:92` | Agreed, LOW. The window lasts milliseconds and the user can send again. | Backlog |
| CX-4-01 | MEDIUM | Two class moves of the same student at once: the last wins and the audit shows the wrong "from" class | `ClassService.java:492` | Agreed, lowered to LOW. Both classes are valid and no data leaks. | **Fixed** |
| CX-4-02 | MEDIUM | The guardian check stops at the first school outside the caller's scope | `GuardianService.java:259` | **False positive** | — |

### By rating (after Claude's check)

| Rating | Count | Fixed | Open |
|---|---|---|---|
| ≥ 7.0 (blocking) | 0 | — | — |
| MEDIUM / 4.0–6.9 | 4 | 2 | 2 |
| LOW | 3 | 2 | 1 |
| False positive | 2 | — | — |

## 4. Claude's rebuttals and additions

- **CX-1-01 (rejected).** Codex read V73 but missed the part that already closes this. Before V73, `app_can_see_school_id` asked "does the school exist?" through `schools` RLS, so the new `schools_family_read` rule would have opened the whole school to a parent. V73 replaces the function: the `exists` now also requires `app_can_see_school(s.id, s.district_id)` (V61), which checks only the staff scope (nationwide, school IDs, district IDs, province IDs) and never `app.family`. `PostgresMigrationTest` (CI, PostgreSQL 18) puts a second child in the same class and school, and checks that the parent's session sees 1 student and 1 enrollment, never 2.
- **CX-4-02 (rejected).** `AccessGuard.requireSchoolInScope` raises `NOT_FOUND` for a school outside the scope, and the loop goes on to the next school. `FORBIDDEN` comes only from `scopeFor(permission)` when the caller lacks `STUDENT_EDIT` altogether, and then every school would fail the same way.
- **CX-2-01 (fixed differently).** Codex proposed carrying the snapshot version. Instead, the import now lays its rows over the sheet's current values, read inside the write transaction, so a teacher's concurrent save is kept rather than turned into a failed job. The sheet's version check still guards the write. Test: `ScoreImportIntegrationTest.aScoreSavedDuringTheImportIsKept`.
- **CX-3-01 (fixed).** `locked_by` is now `<worker>#<attempt>`, and every outcome update must match it. Test: `JobQueueIntegrationTest.anOldAttemptCannotFinishTheJobOfTheNewOne`.
- **CX-3-03 (fixed).** The claim returns no chat for an inactive user, so the message is cancelled. Test: `TelegramSenderIntegrationTest.nothingIsSentToADisabledAccount`.
- **CX-4-01 (fixed).** The move is an `update … where id = ? and class_id = <read class> and status = 'ACTIVE'`; 0 rows returns 409 `VERSION_CONFLICT`.

**What Codex missed.** Both Claude reviewers (code-reviewer CR-01 and security-auditor SEC-01) independently found a **CVSS 8.8 privilege escalation**: a school admin could reset the director's password and log in with the temporary one. Codex had `UserAdminService.java` in bundle 1 and did not report it. Codex also did not report MJ-01 to MJ-03 or SEC-02. The cross-validation added real findings (CX-2-01, CX-3-01, CX-3-03), but it did not replace the in-house reviews.

## 5. False positives

| ID | Cause | Rule for next time |
|---|---|---|
| CX-1-01 | A migration redefines a function that an earlier migration created, and the reviewer judged the earlier version | Tell the reviewer that later `create or replace` statements win, and send the effective function definitions as well |
| CX-4-02 | It assumed which error an out-of-scope check raises, without seeing `AccessGuard` (it was in another bundle) | Always include `shared/security` in every bundle |

## 6. Blocking decision

No Codex finding is at or above CVSS 7.0, so none of them blocks. The only blocking finding in the release review (CR-01 / SEC-01, CVSS 8.8) came from the in-house reviews and was **fixed on 2026-12-14** (`UserAdminService.requireNotOutranked`, test `UserAdminIntegrationTest.aLowerRoleCannotManageAHigherRankedUser`).

## 7. Limits of this review

- Codex saw the code as text, without tools. It could not follow calls across bundles or run tests.
- The frontend was covered only by its login and API-client files. The screens, `src/infra` (Helm, Dockerfiles) and `.github/workflows` were not sent; the security audit covered them.
- One run per bundle and one model. The results may vary between runs.

## 8. Follow-up

| Item | Owner | When |
|---|---|---|
| CX-2-02: check `enrolledOn` against the receiving year's start (with MN-09) | backend-developer | Quality round 2 |
| CX-3-02: stream the Excel export page by page | backend-developer | Quality round 2 |
| CX-3-04: record seen update IDs in the database in the same transaction as the job | backend-developer | Backlog |
| Next cross-validation: include `shared/security` in every bundle; ask Codex to re-check CR-01 and the other fixes | team-leader | Before G3 |
