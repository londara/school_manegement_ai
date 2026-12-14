# Release Verdict — Quality round 2 (Skill 05)

> **Date**: 2026-12-14 · **Branch**: `dev`
> **Round 2 verdict**: **CONDITIONAL**. No finding at or above CVSS 7.0 is open. Both MAJOR findings of the independent re-review (N-01, N-02) are fixed and tested.
> **Status**: **not ready for G3 yet**. The Skill 05 re-evaluation scores **88.2**, under the 90 needed. The remaining gap is mostly completeness and performance, and both depend on PM items P-1 and P-2 (§4).

## 1. Reports

| Report | Verdict |
|---|---|
| [Round 1 verdict](verdict-release-1.md) | REJECT, then fixed; 85.05 |
| [Independent re-review of the round 1 fixes](code-review-release-2.md) | CONDITIONAL, 86.00; new MAJOR findings N-01 and N-02 |
| CI on `dev` | Run 49198060483 passed all 6 jobs (backend, testdata, migrations, helm, frontend, e2e with axe-core). Run 49225482308 at `2055ec0` passed all 6 jobs after one e2e rerun: the first try failed a k6 threshold on a slow runner (VS-006), and the rerun put the book p95 at 8.9 ms. It covers every commit below |

## 2. Fixed in round 2 (with tests)

| ID | Fix | Commit |
|---|---|---|
| N-01 (MAJOR) | Refresh locks the session family. A token replaced within the 30 s grace cannot revive a session after logout or logout-everywhere. Test `aJustRotatedTokenCannotReviveASessionAfterLogoutOrLogoutEverywhere` | d9b9c5e |
| N-02 (MAJOR) | Reset, update, unlock and logout-everywhere need a strictly higher rank, and every role of the target must be inside the caller's scope. Test `noTakeoverOfAnEqualRankOrOfSomeoneWhoAlsoWorksAtAnotherSchool` | d9b9c5e |
| N-03 | Cells formatted as percent, currency or scientific keep their shown text, so the row fails validation and is not imported as 0.75. Test in `ExcelSheetsTest` | this round |
| N-04 | The calculation summary names classes that were skipped because their test was unlocked again (Khmer and English) | this round |
| SEC-03 (rest) | The worker pod gets neither the JWT private key nor the bootstrap credentials, and the worker starts without them. CI checks the rendered chart | this round |
| SEC-04 | Base images are pinned by digest, the Chrome download is checked by SHA-256, and the pushed image is scanned by digest | 52bce61 |
| KM-1 | Two JWT keys are accepted during a rotation; runbook `security/runbook-key-rotation.md` | 8264117 |
| H-2 | Telegram bot secrets are wired as optional Secret keys | 0ae8f23 |
| E2E | Attendance buttons now pass the axe accessible-name rule, and publishing clears the parents' cached summary | ed9ba28, f21960c |

Local checks: backend 360 tests and 0 failures (29 skipped, which need PostgreSQL); frontend 473 tests and 0 failures; tsc and eslint clean; Korean Javadoc check reports 0 findings.

## 3. 7-dimension re-evaluation (after round 2)

| Dimension | Weight | Round 1 (Skill 05) | Re-review (before round 2) | **Round 2** | Reason |
|---|---|---|---|---|---|
| Completeness | 20 % | 80 | 84 | **85** | N-03 and N-04 are closed. T01, the full-size load runs, T08 and T13 are still carried over (P-1, P-6) |
| Traceability | 15 % | 92 | 93 | **93** | Every fix cites its review ID |
| Security | 20 % | 84 | 78 | **87** | N-01, N-02, the SEC-03 rest, SEC-04 and KM-1 are closed. Still open: SEC-05 (P-3), the SEC-06 anchor outside the database, the SEC-10 lockout (P-4) and N-05 (Chromium sandbox off) |
| Performance | 10 % | 85 | 86 | **86** | Still no full-size or national-scale run (P-1, P-2) |
| Readability | 15 % | 87 | 87 | **87** | Unchanged |
| Standards | 10 % | 85 | 92 | **92** | Unchanged |
| Test coverage | 10 % | 88 | 88 | **90** | Tests added at each new defect. The MN-01 rollback path and CX-4-01 still have no test |
| **Weighted** | | **85.05** | **86.00** | **88.20** | |

- These are the round 2 author's own scores. A second independent re-review should confirm them before G3.
- Security and test coverage have reached what the team can do alone. Getting to 90 needs P-1 (full-size load runs: completeness and performance) and a decision on P-3 and P-4 (security).

## 4. PM decisions still needed

The items are unchanged from [round 1 §5](verdict-release-1.md): P-1 (`sms_load` password reset to run the full-size load tests), P-2 (national-scale test before G3 or before production), P-3 (SEC-05, cross-school staff assignment), P-4 (MN-10 per-IP login limit, and the SEC-10 lockout with it), P-5 (API-SCH-06 and API-STU-02), and P-6 (official sheets, EXT-001/002/010, m-6).

New for the PM: **N-05**. Chromium runs with `--no-sandbox` on the worker (`pdfNoSandbox: true`). The worker no longer holds signing keys, and its outbound traffic is limited. The two choices are: accept the remaining risk, or turn the sandbox on where the nodes allow it.

## 5. Backlog (LOW / NIT)

N-06 (one unreadable value fails every nightly refresh), N-07 (`release()` reads then deletes, not atomic), N-08 (the heartbeat is not tied to the lock token), N-09 (idempotency answers kept 24 h), N-10 (table role), the SEC-06 external anchor, CX-3-04, and NT-01/03/04.

## 6. Skill 05 DoD

- [x] Cross-validation with another vendor at least once (Codex, round 1)
- [x] No finding at or above CVSS 7.0
- [x] Supply chain: SBOM, 0 banned licences, images pinned by digest
- [ ] 7-dimension Skill 05 re-evaluation ≥ 90 (now 88.2; needs P-1 to P-4)
- [x] All reports written
- [ ] PM approval: G3 release gate
