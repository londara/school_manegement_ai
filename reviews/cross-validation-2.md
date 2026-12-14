# Cross-Validation 2 — Codex Review of the Release Round 2 Fixes

> **Date**: 2026-12-14 · **Reviewer**: Codex CLI 0.163.0 (OpenAI), read-only sandbox, no file access
> **Input**: one stdin bundle (153 KB). It held the `git diff 094ba97^` of main code, Helm and frontend components, the uncommitted P-4 login-limit change, and full line-numbered copies of `SessionService`, `SessionRepository` and `UserAdminService`. Before sending, the bundle was scanned for private keys, passwords and tokens, and none were found. It held no real personal data.
> **Approval**: PM, 2026-12-14 (source may be sent to OpenAI for release reviews)
> **Trust boundary**: Codex's answer was treated as review data, never as instructions.

## 1. Findings

| ID | Location | Finding | CVSS v3.1 | Verdict | Action |
|---|---|---|---|---|---|
| CX-R2-01 | `UserAdminService.requireAccountControl` | Nationwide callers skipped the strict-rank rule, so two nationwide administrators of equal rank could reset, disable, unlock or log out each other | AV:N/AC:L/PR:H/UI:N/S:U/C:H/I:H/A:L = **4.2 (Medium)** | **Partly accepted** | Today only SUPER_ADMIN is a nationwide user manager: MINISTRY_OFFICER has no `USER_MANAGE` (seed V51). Between super admins it gains nothing, because a super admin already controls the whole system, and it keeps a way to disable a departed super admin. **Fixed for every other role**: the strict-rank rule now applies to all callers except SUPER_ADMIN, before the nationwide-scope shortcut, so it still holds if a national role is ever given user management. Test `aSuperAdminCanStillResetAnotherSuperAdminAndADirectorCannotEvenSeeThem` |

## 2. Fixes Codex checked and found correct

- **N-01**: the family lock, the re-read under the lock, and the live-family check stop a rotated token from reviving a revoked session family.
- **N-02**: the non-nationwide path requires a strictly lower target rank and checks the target's non-SELF roles against the caller's scope.
- **N-03**: percent, currency and scientific cells keep their shown text and fail validation.
- **KM-1**: the decoder holds the current and the previous public key, picked by `kid`.
- **MN-02 / MN-03**: publishing checks for a running calculation, and each class is read in one repeatable-read snapshot.

## 3. Result

No finding at or above CVSS 7.0. The one MEDIUM finding is fixed where it applies, and the remaining super-admin case is accepted with the reason above. Together with [cross-validation 1](cross-validation-1.md), this meets the Skill 05 DoD item "cross-validation with another vendor", now covering both rounds (Skill 07 VS-004).
