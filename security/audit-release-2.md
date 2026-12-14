# Security Audit — Release Rounds 2 and 3 (re-audit)

> **Date**: 2026-12-14 · **Auditor**: security-auditor (Claude) · **Branch**: `dev`
> **Previous**: [audit-release-1.md](audit-release-1.md) (round 1: REJECT on SEC-01, CVSS 8.8; fixed)
> **Inputs**: [code review round 2](../reviews/code-review-release-2.md), [code review round 3](../reviews/code-review-release-3.md) (independent), [Codex round 2](../reviews/cross-validation-2.md), the round 2–3 commits
> **Per ADR-012**: this is the per-release L2 AI audit record.

## 1. Verdict

**CONDITIONAL APPROVE.** No open finding at or above CVSS 7.0. The highest open finding is **SEC-10 (account lockout by others)**, which is accepted for the pilot pending the PM's signature. Every other MAJOR finding from rounds 2 and 3 is fixed and tested.

## 2. Findings of rounds 2 and 3

| ID | Area | CVSS v3.1 | Status | Evidence |
|---|---|---|---|---|
| N-01 | Grace refresh revived a revoked session (OWASP A07) | about 4.8 (AV:N/AC:H/PR:N/UI:N/S:U/C:L/I:L/A:N) | **Fixed** | Family lock in `SessionService.refresh`; test `aJustRotatedTokenCannotReviveASessionAfterLogoutOrLogoutEverywhere`; confirmed by Codex and by the round 3 review |
| N-02 | Equal-rank or cross-school account takeover (A01) | 6.8 | **Fixed** | `UserAdminService.requireAccountControl`; test `noTakeoverOf…` |
| CX-R2-01 | Nationwide equal-rank control (A01) | 4.2 | **Fixed** for every role except SUPER_ADMIN (accepted: a super admin already controls the system) | Test `aSuperAdminCanStillReset…` |
| N3-01 | Parallel guesses passed the lock after P-4 (A07) | 5.9 | **Fixed**: an atomic attempt counter before the password check | Test `parallelGuessesFromManyAddressesAreCappedAtTheLockLimit`. It fails on the old code (more than 5 guesses checked) and passes now |
| SEC-03 | PDF renderer and worker secrets | see audit 1 | **Fixed**: clean Chromium environment, no JWT signing key or bootstrap password in the worker, worker egress policy | `ChromiumPdfRendererTest`, `JwtKeysTest`, CI Helm render check |
| SEC-04 | Supply chain | — | **Fixed**: base images pinned by digest, Chrome download checksum, scan by digest after push | Dockerfiles, `deploy.yml` |
| KM-1 | Key rotation | — | **Fixed**: two verification keys during a rotation; runbook | `runbook-key-rotation.md` |
| SEC-10 | Anyone can lock an account with 6 wrong passwords | 5.3 (AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:L) | **Accepted for pilot** (to sign at G3) | prod-gate checklist §3 |
| SEC-05 | Cross-school staff assignment | see audit 1 | **Accepted for pilot** (PM, P-3) | prod-gate checklist §3 |
| N-05 | Chromium without sandbox | LOW (re-review 2) | **Mitigated, acceptance still to sign**: the worker JVM is non-dumpable before an unsandboxed Chromium starts, so the keys it holds (N3-04) can't be read through `/proc` | `NonDumpable`, `NonDumpableTest` (Linux, CI); prod-gate checklist §3 |
| N3-02 | Caller rank counts roles at other schools | 3.8 | **Fixed**: the caller's rank now counts only roles whose scope covers every place the target works, and the school being granted (round 3, after the PM's G3 hold) | Test `aDirectorElsewhereIsStillOnlyASchoolAdminHere`. It fails on the old code (the reset went through) |
| N3-03 | Client address behind the load balancer | LOW | **Production check added** (checklist item 14) | |
| N3-05 | Family lock on the oldest row vs retention | NIT | **Fixed**: on PostgreSQL a transaction advisory lock on the family, which needs no row | Test `aSessionFamilyLockDoesNotDependOnAnyRowStillExisting` (PostgreSQL, CI) |
| SEC-06 | Audit chain anchored only inside the database | LOW | **Fixed**: the nightly check writes each day's per-chain row count and last hash to the file store once (`audit-anchors/<day>.json`) and compares the last 7 days with it; a mismatch raises `sms.audit.anchor.mismatch` and a critical alert. The prefix must be write-once (checklist item 8) | Tests `theAnchorOutsideTheDatabaseCatchesADeletedDayAndARecomputedChain`, `anchorDifferencesNameEveryChainThatChanged` |
| N-06..N-10, N3-07, CX-3-04, NT-01/03/04, MN-01 | Backlog (LOW / NIT) | — | **Fixed** 2026-12-14 (commit `2e719fd`): PARTIAL refresh keeps sensitive counts, atomic lock release and hold, lock-token heartbeat, idempotency answers kept 1 h, table region label, one rank helper, Telegram update dedup in the database, `Like` escaping, `AfterCommit`, result-weights record, rollback test | Tests named in the commit |

## 3. Controls checked in this round

| Control | Result |
|---|---|
| Secrets in git | gitleaks L1 on every commit (all passed), L2 on every push |
| Dependency and image vulnerabilities | Trivy and CodeQL green on `dev`; images scanned before and after push |
| Personal data in logs | No change this round. The new `DuplicateKeyException` handler logs only the request ID and path |
| Authentication | Session family lock, atomic attempt counter, login limits per username + address (10 a minute) and per address (300 a minute) |
| Authorisation | Strict rank and scope for every account action; SUPER_ADMIN the only exception |
| Data sent outside | Codex bundle checked for secrets; no real personal data (PM approval 2026-12-14) |

## 4. Conditions for G3

1. The PM signs the four open risk acceptances in `prod-gate-checklist.md` §3: SEC-10, VS-003, N-05, plus P-2 and P-3, which are already decided.
2. ADR-012 is approved.
3. Before go-live, the 14 prod-gate items are ticked.
