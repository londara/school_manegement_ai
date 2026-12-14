# Code Review Report: Release 1, round 3 (independent Skill 05 re-evaluation before G3)

> **Author**: code-reviewer agent (independent static review)
> **Date**: 2026-12-14
> **Scope**: committed `094ba97^..b5578a3` on `dev` plus the uncommitted working tree (`git diff HEAD`: P-4 login limit, CX-R2-01, trace tags, `tools/trace-requirements.mjs`, prod-gate checklist §3). New documents: `reviews/cross-validation-2.md`, `docs/design/adr/ADR-012-l2-ai-audit-per-release.md`, `deliverables/`, `docs/.harness-state.yaml`, `reviews/standard-validation-20261214.md`.
> **Verdict**: **CONDITIONAL APPROVE**. No open finding at CVSS 7.0 or above, no REJECT rule broken. N-01, N-02, N-03, N-04, SEC-03 (signing key), SEC-04 and KM-1 are closed correctly. But the uncommitted P-4 change removes the only atomic per-account bound on password guessing, and the stated reason for it ("the account lock after 5 wrong passwords still caps guessing") does not hold under parallel requests (N3-01, MAJOR, CVSS 5.9). **Weighted score 87.05, under the 90 threshold.**

---

## 1. Method

- Static reading only. No Maven build, no tests run (another build may be running). Read-only tools run: `node tools/trace-requirements.mjs` (126 requirements, 26 without a code tag of which 11 are Won't/Could, 34 without a test tag) and `node tools/check-javadoc-korean.mjs` (0 findings).
- Scores were formed from the code before reading `reviews/verdict-release-2.md` §3 (88.2). Earlier reports were used only for the history of finding IDs; every "fixed" claim was checked in the code.
- Read in depth: `SessionService`, `SessionRepository`, `RetentionJob` (session deletion), `UserAdminService` (all callers of the three rank checks, `checkGrant`), seed `V51__seed_roles_permissions.sql` (who holds `USER_MANAGE`), `AuthController.login`, `LoginService.login`, `AccountRepository.recordFailure/recordSuccess`, `RateLimiter`, `JwtConfig` (Argon2 bound, decoder), `JwtKeys`, `ExcelSheets.text`, `period-actions.tsx`, Helm `_helpers.tpl`/`api.yaml`/`worker.yaml`/`values.yaml`, `ci.yml` helm check, `ChromiumPdfRenderer`, `ReportBookHtml`, Dockerfiles, and the new/changed tests.

## 2. Answers to the five specific checks

### 2.1 Is N-01 closed? — **Yes.**

`SessionService.refresh` (`src/backend/src/main/java/kh/sms/auth/application/SessionService.java:127-149`) now locks the family (`SessionRepository.lockFamily`, `:155-160`, `select … for update` on the family's first row), re-reads its own row under the lock, and in the grace branch issues a token only if `familyLive` (`:170-175`) finds an unrevoked, unexpired token in the family. Every revocation path locks the same row first: `revokeFamily` (`:140-144`) and `revokeAllForUser` (`:185-200`, all families of the user). In READ COMMITTED:

- refresh first, then logout: logout waits on the lock; its `update` is a new statement and also revokes the token the refresh just made. Correct.
- logout first, then refresh: the refresh waits, re-reads, and either sees `LOGOUT` (non-ROTATED → `SESSION_REVOKED`) or, for a ROTATED token, `familyLive` = false. Correct.
- logout-all, admin "log out everywhere", password reset and password change go through `revokeAllForUser`, which locks every family. Correct.
- `REUSE_DETECTED` revokes the family, so a later grace use finds no live row. Correct.

Tests: `AuthFlowIntegrationTest.aJustRotatedTokenCannotReviveASessionAfterLogoutOrLogoutEverywhere` (`src/backend/src/test/java/kh/sms/auth/AuthFlowIntegrationTest.java:228-253`) covers logout and logout-all inside the grace. Not covered: password reset by an admin directly, and a real concurrent refresh-versus-logout (the lock is only exercised serially).

Residual races (none material):
- If the retention job deletes the family's first row (`RetentionJob.java:135-136`, `revoked_at < retention`) while a refresh is computing `min(id)`, `lockFamily` can return no row and proceed without a lock. Families live indefinitely by rotation, so the first row will eventually be old and deleted, after which the next-oldest row becomes the lock row. The window is a single statement wide. NIT (N3-05).
- By design, a rotated token used inside 30 s forks a second live branch in the same family without detection (MJ-01 trade-off). A logout still kills both branches. Unchanged, accepted.

### 2.2 Is the account-control rule correct for every caller type? — **Yes, with one pre-existing gap (N3-02).**

`requireAccountControl` (`src/backend/src/main/java/kh/sms/auth/application/UserAdminService.java:567-604`) now applies strict rank (`targetRank >= callerRank` refused) to every caller except a holder of `SUPER_ADMIN`, and only then the nationwide shortcut, then requires every non-SELF role of the target to be inside the caller's scope. It is called from `update`, `resetPassword`, `unlock`, `logoutEverywhere` (`:302, :403, :425, :444`).

Per caller type (`USER_MANAGE` is held only by SUPER_ADMIN, SCHOOL_DIRECTOR and SCHOOL_ADMIN, `src/backend/src/main/resources/db/seed/V51__seed_roles_permissions.sql:42, 62, 68`):

| Caller | Result | Correct? |
|---|---|---|
| SUPER_ADMIN (rank 100, scope all) | May manage anyone, including another super admin | Yes, accepted (CX-R2-01; keeps a way to disable a departed super admin) |
| SCHOOL_DIRECTOR (50) | Admin/teacher of own school only; not another director; not anyone who also holds a role at another school or district | Yes (test `noTakeoverOfAnEqualRankOrOfSomeoneWhoAlsoWorksAtAnotherSchool`) |
| SCHOOL_ADMIN (40) | Teachers of own school only; not a peer admin | Yes (same test, all four actions) |
| Ministry/province/district officer | No `USER_MANAGE`, refused earlier by the guard | Yes; and if ever granted, the rank rule now applies before the nationwide shortcut |

Gap (N3-02): `callerRank` is the maximum over **all** the caller's roles, whatever school they are in (`:571-572`; the same in `requireNotOutranked` `:542-544` and `checkGrant` `:457-460`). A user who is SCHOOL_ADMIN at X and SCHOOL_DIRECTOR at Y (or DISTRICT_OFFICER anywhere) acts at X with rank 50 (or 60): they can reset the password of a peer admin at X, and `checkGrant` lets them **give SCHOOL_DIRECTOR at X** to another user. With P-3 (cross-school staff) accepted for the pilot, mixed assignments are more likely. Pre-existing since BR-052, not introduced by this round.

### 2.3 Does P-4 weaken brute-force protection? — **Yes (N3-01).**

Before: `login:user:<name>` 5/min (atomic Redis increment, `RateLimiter.java` `check`) and `login:ip` 20/min. After (`src/backend/src/main/java/kh/sms/auth/api/AuthController.java:46-49, 180-183`, uncommitted): `login:user:<name>:<ip>` 10/min and `login:ip` 300/min. There is no longer any per-account bound that is independent of the address.

The PM note says the 5-try lockout still caps guessing. It does so only for sequential requests. `LoginService.login` (`src/backend/src/main/java/kh/sms/auth/application/LoginService.java:109-131`) reads `locked_until` **before** verifying the password, and `recordFailure` sets the lock only after the hash is checked. The Argon2 encoder is bounded to `max(… )` concurrent hashes with a 10 s wait (`JwtConfig.java:96-101`, `SecurityProperties` `waitTimeout` default `10s`), so every request that read the row before the 5th failure committed waits in the queue and is then verified. A burst from many addresses (trivial with IPv6, where every /128 is a new key) gets every queued guess verified: on the order of the hash throughput times 10 s per pod, per 15-minute lock cycle, instead of 5. The removed per-username limiter was what masked this race.

The same change amplifies SEC-10 (lockout as denial of service): one address may now send 300 attempts a minute, enough to lock 60 accounts a minute (was 4). SEC-10's lockout is listed as open in `verdict-release-2.md` but is **not** in the risk-acceptance table (`security/prod-gate-checklist.md` §3).

Tests: `loginIsRateLimitedPerUsernameAndAddress` and `aWholeSchoolBehindOneAddressCanLogIn` (`AuthFlowIntegrationTest.java:352-379`) test the new keys; nothing tests parallel guesses against the lockout.

### 2.4 Is anything in the open list higher than recorded?

| ID | Recorded | Now | Reason |
|---|---|---|---|
| SEC-10 (lockout) | MEDIUM 5.3, open | **Same base score, higher likelihood**; must be risk-accepted or fixed | P-4 raised the per-address limit 15× (see 2.3). Not in §3 risk acceptances |
| N-05 (Chromium no sandbox) | LOW, risk acceptance to sign | LOW stays | `ReportBookHtml` escapes every value and sets CSP `default-src 'none'` (`ReportBookHtml.java:15, 28`), so script injection is blocked. But the acceptance text ("The worker has no signing key and limited egress") understates what a renderer escape reaches: the worker still holds `DB_PASSWORD`, `APP_CRYPTO_KEYS` (the PII column key), the file-signing and S3 keys, and has egress to the in-namespace DB (`_helpers.tpl` `$required`; `values.yaml:122` `pdfNoSandbox: true`). N3-04 |
| SEC-05 / P-3 | MEDIUM 5.4, accepted | Same | Accepted for 1–3 schools. Note that it feeds N3-02 |
| SEC-06 anchor | LOW 2.2 | Same | |
| N-06..N-10, CX-3-04, NT-01/03/04 | LOW / NIT | Same | Re-read; no change in reach |

### 2.5 Test coverage of the new code

| Change | Test | Covered | Missing |
|---|---|---|---|
| N-01 | `AuthFlowIntegrationTest:228-253` | Logout and logout-all inside the grace | Admin password reset path, concurrent refresh vs logout |
| N-02 / CX-R2-01 | `UserAdminIntegrationTest:259-305` | Equal rank on 4 actions; director allowed; two-school teacher; super admin → super admin; director cannot see super admin | Caller with a higher role at another school (N3-02) |
| N-03 | `ExcelSheetsTest` (`aPercentOrCurrencyCellKeepsItsShownTextSoTheRowFailsValidation`) | `0%`, scientific, currency | Locale with comma decimals (code is safe: falls back to stored number) |
| N-04 | `school-scores.test.tsx:163-175` | `unlocked` list and its message | — |
| SEC-03 | `JwtKeysTest.aProcessThatIssuesNoTokensStartsWithoutTheSigningKey`; `ci.yml:201-205` renders the chart and greps the worker env | Good, including a CI guard | — |
| P-4 | `AuthFlowIntegrationTest:352-379` | New keys | Parallel guesses vs lockout |

## 3. Status of earlier findings

| ID | Status | Evidence |
|---|---|---|
| N-01 (MAJOR) | **Fixed** | §2.1 |
| N-02 (MAJOR) | **Fixed** | `UserAdminService.java:567-604`; §2.2. Residual N3-02 is a separate, older issue |
| CX-R2-01 (Codex, 4.2) | **Fixed** for every role except SUPER_ADMIN; super-admin case accepted with reason | `UserAdminService.java:575-583`; `cross-validation-2.md` |
| N-03 | **Fixed** | `src/backend/src/main/java/kh/sms/jobs/ExcelSheets.java:297-309` (plain-number regex; otherwise shown text) |
| N-04 | **Fixed** | `src/frontend/src/components/scores/period-actions.tsx:146, 243-248`; km + en keys |
| SEC-03 | **Fixed** (signing key, bootstrap credentials) / rest accepted via N-05 | `JwtKeys.java` `from(jwt, signs)`; `JwtConfig.jwtKeys`; `_helpers.tpl` api/worker split; CI check |
| SEC-04 | **Fixed** | Base images pinned by digest (`src/backend/Dockerfile:9, 19`, `src/frontend/Dockerfile:7, 16`), Chrome zip `sha256sum -c` (`src/backend/Dockerfile:48`) |
| KM-1 | **Fixed** | `JwtConfig.jwtDecoder` current + previous key by `kid`; `security/runbook-key-rotation.md` |
| MN-10 / P-4 | **Changed, new defect** | N3-01 |
| SEC-05 / P-3 | Accepted (pilot) | `prod-gate-checklist.md` §3 |
| SEC-06 anchor, SEC-10 lockout, N-05..N-10, CX-3-04, NT-01/03/04 | Open (backlog / acceptance) | §2.4 |

## 4. New findings

Severity: CRITICAL = blocks release; MAJOR = fix before G3; MINOR = fix in the Quality phase or risk-accept; LOW/NIT = backlog.

| ID | Severity | CVSS 3.1 | Location | Problem | Recommended fix |
|---|---|---|---|---|---|
| **N3-01** | **MAJOR** | **5.9** `AV:N/AC:H/PR:N/UI:N/S:U/C:H/I:N/A:N` | `AuthController.java:46-49, 180-183` (uncommitted); `LoginService.java:120-131`; `AccountRepository.recordFailure` | P-4 removed the address-independent per-username limit. The 5-try lockout is check-then-act (lock read before the Argon2 check, set after), and the bounded hasher queues requests for up to 10 s, so a parallel burst from many addresses gets far more than 5 guesses verified per 15-minute lock cycle. The PM's premise for P-4 is therefore not true. P-4 also raises the per-address rate 15×, so one address can lock 60 accounts a minute (SEC-10) | Keep the P-4 per-username+address key, and add back an address-independent per-account cap that a school cannot hit by normal use (for example 30/min, or count failures only). Make the lockout atomic: increment a per-account failure counter in Redis (or `update … returning` / `select … for update` on the user row) **before** verifying, and refuse when it exceeds 5. Add a test that sends 20 parallel wrong passwords and asserts at most 5 verified failures. Record the SEC-10 lockout in §3 risk acceptances or replace it with a progressive delay |
| **N3-02** | MINOR | 3.8 `AV:N/AC:L/PR:H/UI:N/S:U/C:L/I:L/A:N` | `UserAdminService.java:457-460` (`checkGrant`), `:542-544` (`requireNotOutranked`), `:571-572` (`requireAccountControl`) | Caller rank is the maximum over all the caller's roles at any school. A school admin at X who is director at Y (or a district officer) can reset a peer admin at X and can grant SCHOOL_DIRECTOR at X. Pre-existing since BR-052; more likely with P-3 | Compute the caller's rank only from roles whose scope covers the target school (for grants: covers `role.schoolId`). Add a test: admin at X + director at Y → reset peer admin at X → 403; grant SCHOOL_DIRECTOR at X → 403 |
| N3-03 | LOW | — | `application.yml:50` (`forward-headers-strategy: native`); `security/prod-gate-checklist.md` | Every IP-keyed control (login, password reset, idempotency owner, login history) and now the P-4 rule depend on the backend seeing the real client address. Tomcat trusts all private ranges as proxies. If the data-center load balancer SNATs traffic to a private address, either every school shares one address (300/min nationwide) or, if the ingress passes client `X-Forwarded-For` through, the address can be forged. No gate item checks this | Add a prod-gate item: from an outside client, confirm `login_history.ip_address` shows the real public address and that a forged `X-Forwarded-For` is ignored (ingress-nginx `use-forwarded-headers: false`, `externalTrafficPolicy: Local` or PROXY protocol) |
| N3-04 | LOW | — | `security/prod-gate-checklist.md` §3 row "N-05" | The acceptance says the worker "has no signing key and limited egress". It still holds the DB password and the PII column key (`APP_CRYPTO_KEYS`) and can reach the DB. The PM would sign an understated risk | Reword the risk: "a renderer escape reads the worker's environment: DB password, column key, file-signing and S3 keys". Optionally move `APP_CRYPTO_KEYS` out of the worker if no job needs it |
| N3-05 | NIT | — | `SessionRepository.java:155-160`; `RetentionJob.java:135-136` | `lockFamily` locks `min(id)` of the family; retention can delete that row, and a refresh that races the deletion proceeds without a lock. Window of one statement | Lock on a stable key (for example `pg_advisory_xact_lock(hashtext(family_id))`, or a `session_families` row) |
| N3-06 | LOW (process) | — | `docs/design/adr/ADR-012-l2-ai-audit-per-release.md` §2; `security/` | ADR-012 requires `security/audit-release-N.md` for every G3 round. Only `audit-release-1.md` exists; round 2/3 security changes (N-01, N-02, SEC-03, KM-1, P-4) have no security-auditor report, only this review and Codex | Write `security/audit-release-2.md` (short delta audit), or amend ADR-012 to allow the code review plus Codex to stand in for a delta round |
| N3-07 | NIT | — | `UserAdminService.java:457, 542, 571` | The caller-rank and target-rank queries are written three times; one helper would also be the single place to fix N3-02 | Extract `callerRank(caller, schoolId)` / `targetRank(userId)` |

No new CRITICAL finding. No finding at CVSS 7.0 or above.

## 5. Mandatory rule check (changed code)

| Rule | Result |
|---|---|
| `// source:` or `// req:` on changed files | PASS (new tags `NFR-SEC-RATE`, `NFR-OPS-DOC`, `NFR-COMPAT-03`, `NFR-SEC-CHANNEL`, `FR-OPS-003`, `CX-R2-01`) |
| Korean + English Javadoc | PASS, `check-javadoc-korean.mjs` 0 findings |
| No `double`/`float` for scores | PASS (`ExcelSheets` uses `BigDecimal` for comparison only) |
| No PII in plain-text logs | PASS (`JwtKeys` logs only that no key is present) |
| No hard-coded secrets | PASS (worker throw-away key is generated at start-up, never stored) |
| No `System.out`/`System.err` | PASS |
| Directory write scopes | PASS |

## 6. 7-dimension score (independent)

| Dimension | Weight | Score | Evidence |
|---|---|---|---|
| Completeness | 20 % | **85** | N-01..N-04, SEC-03 signing key, SEC-04, KM-1 done; runbooks and deliverables drafted (`deliverables/06-ops/RUNBOOK.md`, `security/runbook-key-rotation.md`). Still missing: P-1 full-size load runs (only `qa/test-report-release-1.md:192` dev-PC runs; no new results), P-2 (accepted to production), T08/T13, P-5/P-6 items; `security/prod-gate-checklist.md` §4 incident runbook still to write |
| Traceability | 15 % | **91** | Every change cites its finding ID in `// req:` and next to the code. `trace-requirements.mjs` now expands `A/B` lists; 126 requirements, 100 with a code tag, 92 with a test tag. 15 Must requirements still have no code tag (NFR-PERF-04, NFR-SCALE-01, NFR-AVAIL-01..03, NFR-COMPAT-02, NFR-OPS-BACKUP/MAINT, CONST-*); several are ops/legal and belong to documents, but the CSV does not point to those documents |
| Security | 20 % | **84** | Closed well: N-01 (family lock + live check), N-02/CX-R2-01, SEC-03 key split with CI guard, SEC-04 digests, KM-1 kid rotation, CSP on PDF HTML. Open: N3-01 (5.9, introduced by P-4), N3-02 (3.8), SEC-10 lockout amplified and not risk-accepted, SEC-05 accepted, SEC-06 anchor, N-05 acceptance unsigned and understated |
| Performance | 10 % | **85** | No change in hot paths; `lockFamily` adds one indexed `for update` per refresh (`ix_user_sessions_family`). Pilot-scale k6 smoke green after rerun (VS-006). No full-size or national-scale run |
| Readability | 15 % | **88** | Clear reason comments at each fix (`SessionService.java:141-148`, `ExcelSheets.java:297-300`, `_helpers.tpl:37-38`). Rank logic duplicated three times (N3-07); `UserAdminService` keeps growing |
| Standards | 10 % | **90** | Korean Javadoc 100 % with CI gate; harness state file, ADR-012, Codex round 2 done (VS-004, VS-005 closed). Gaps: no security audit for this round as ADR-012 requires (N3-06); §3 risk acceptances N-05 and VS-003 unsigned; ADR-012 still PROPOSED |
| Test coverage | 10 % | **89** | A test for every fix (backend, frontend, CI chart check). Missing exactly at the risky edges: concurrency for N-01 and the lockout (N3-01), cross-school caller rank (N3-02), admin password reset within the grace |
| **Weighted** | | **87.05** | |

0.20×85 + 0.15×91 + 0.20×84 + 0.10×85 + 0.15×88 + 0.10×90 + 0.10×89 = 17.00 + 13.65 + 16.80 + 8.50 + 13.20 + 9.00 + 8.90 = **87.05**

Comparison with the author's Skill 05 re-evaluation (`reviews/verdict-release-2.md`, 88.2): difference 1.15 points, under the 10-point rule, so no self-rationalisation flag. Largest dimension gap: Security 87 → 84, because the re-evaluation did not see N3-01 (the P-4 change was uncommitted) or N3-02.

### How the score would move

| If | Change | Total |
|---|---|---|
| P-1 full-size runs pass against NFR-PERF | Completeness 85 → 88, Performance 85 → 91 | 88.25 |
| + N3-01 fixed (atomic lockout + per-account cap, with a parallel test) and SEC-10 recorded or fixed | Security 84 → 88, Test coverage 89 → 90 | 89.15 |
| + N3-02 fixed with test | Security 88 → 89 | 89.35 |
| + the 15 untagged Must requirements traced to code or documents in the CSV, and N3-06 written | Traceability 91 → 94, Standards 90 → 92 | **≈ 90.0** |

P-1 alone does not reach 90. The cheapest path is N3-01 (small code change) plus P-1, then traceability of the untagged Musts.

## 7. Verdict

| Item | Verdict |
|---|---|
| Release verdict | **CONDITIONAL APPROVE** (no CVSS ≥ 7.0; no REJECT rule broken) |
| G3 threshold (90) | **Not met: 87.05** |
| Fix before G3 | N3-01 (or revert P-4's removal of the per-username key and keep the 300/min address limit, which still solves the shared-school-address problem) |
| Fix in the Quality phase or risk-accept with a date | N3-02, SEC-10 lockout (add to §3), N3-04 wording, N3-06 |
| Backlog | N3-03 (as a gate checklist item), N3-05, N3-07, earlier N-06..N-10, CX-3-04, NT-01/03/04 |

---

**Reviewer sign-off**

| Date | Agent | Note |
|---|---|---|
| 2026-12-14 | code-reviewer | Independent static re-evaluation of `094ba97^..HEAD` plus the working tree; no build or test run |
| | (human review) | PM: N3-01 fix or a revised P-4 decision; SEC-10 and N-05 risk acceptances |
