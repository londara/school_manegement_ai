# Release Verdict — Quality round 1 (Skill 05)

> **Date**: 2026-12-14 · **Branch**: `dev`
> **Round 1 verdict**: **REJECT**. There was 1 blocking finding (CR-01 / SEC-01, CVSS 8.8). It has been fixed and tested.
> **Status after the fixes**: **not ready for G3 yet**. No finding at or above CVSS 7.0 remains, but the Skill 05 re-evaluation scores **85.1**, under the 90 needed. A second round is needed, and some items need PM decisions (§5).

## 1. Reports

| Report | Verdict |
|---|---|
| [QA test report](../qa/test-report-release-1.md) | CONDITIONAL. Regression clean (backend 344, frontend 473, testdata 36, E2E 24, 0 failures); coverage 93.3 % backend lines, 93.9 % frontend lines |
| [Code review](code-review-release-1.md) | REJECT (CR-01); independent 7-dimension score 82.35 |
| [Security audit](../security/audit-release-1.md) | REJECT (SEC-01, the same defect as CR-01) |
| [Cross-validation (Codex)](cross-validation-1.md) | 9 findings: 7 accepted, 2 false positives, none blocking |

Supply chain:
- **Licences:** checked across all 219 backend runtime dependencies and the frontend production dependencies, with **0 GPL, AGPL or SSPL**. Logback, `jakarta.annotation` and `jakarta.transaction` are dual-licensed and used under EPL-2.0. `sharp` is LGPL-3.0 and loaded as a separate library.
- **Scans:** the SBOM is generated in Security. Security (gitleaks, Trivy, SBOM) and CodeQL ran on `dev` for the first time and passed. The six CodeQL alerts were dismissed with reasons: the CSRF alert is a false positive, and the other five flag test-only SQL.

## 2. Fixed on 2026-12-14 (with tests)

| ID | Severity | Fix |
|---|---|---|
| CR-01 / SEC-01 | **CVSS 8.8** | Nobody resets the password of, updates, disables, unlocks, logs out or changes the roles of a user ranked above them (BR-052) |
| MJ-01 | MAJOR | Refresh token: one more use is allowed within 30 s (answer lost on a weak network, two tabs); later reuse still revokes the device session. TM-002 updated |
| MJ-02 | MAJOR | Temporary passwords are no longer stored in Redis for idempotent replays; a repeat returns `REQUEST_ALREADY_DONE` |
| MJ-03 | MAJOR | Excel imports read the stored number when the display format rounds it (7.5 shown as "8") |
| SEC-02 | 6.1 | Open redirect after login (`/\t/evil`) closed |
| SEC-07 | 2.2 | PostgreSQL error detail (row data) kept out of logs |
| SEC-04 (part) | — | Security and CodeQL now also run on pushes to `dev` |
| CX-2-01 | MEDIUM | A score saved during an import job is kept |
| CX-3-01 | MEDIUM | A stuck job attempt cannot record its outcome over the new attempt |
| CX-3-03 | 4.3 | No Telegram messages to an account disabled after they were queued |
| CX-4-01 | LOW | Two class moves at once: the second gets 409 |

After the fixes: backend 350 tests and frontend 474 tests, 0 failures. CI for the first batch passed in all 6 jobs (run 49191263001).

## 3. Open findings for round 2 (the team can do these)

| ID | Severity | Item |
|---|---|---|
| SEC-03 | 6.3 | Chromium (PDF) inherits every worker secret; give it a clean environment |
| SEC-04 (rest) | 6.6 | Pin base images by digest; checksum the Chrome download; push the scanned image |
| SEC-10 | 5.3 | Sequential parent usernames + hard lockout → anyone can keep parents locked out |
| CX-2-02 / MN-09 | MEDIUM | Transfer first day before the receiving school year |
| CX-3-02 | MEDIUM | National Excel export holds all schools in memory |
| MN-01, MN-02, MN-03 | MINOR | Result calculation lock, publishing while a calculation waits, a narrow window for stale results |
| MN-04 | MINOR | Report book and screens use 2 decimals while the calculator uses the `score_decimals` setting |
| MN-05, MN-06, MN-08 | MINOR | Duplicate key → 500; family result after a class change; a decryption error is swallowed in the refresh job |
| MN-07 | MINOR | 35 public declarations have English-only Javadoc (project rule: Korean + English) |
| SEC-06, SEC-08, KM-1, H-1…H-5 | LOW / info | Audit hash chain never verified; alert when Telegram linking pauses; JWT key rotation; CSP `unsafe-inline`; Helm hardening |
| QA C-2 | — | No automated accessibility check: add axe-core to the Playwright pages |
| L3 | — | No project prod-gate checklist yet (the audit proposes 11 items, §11) |
| CX-3-04, NT-01…NT-04 | LOW / NIT | Backlog |

## 4. 7-dimension re-evaluation (Skill 05, after the fixes)

| Dimension | Weight | Sprint 7 self-score | Code review (before fixes) | **Skill 05 (after fixes)** | Reason |
|---|---|---|---|---|---|
| Completeness | 20 % | 80 | 80 | **80** | Features done; T01, the full-size load runs, T08's form layout and T13 (official sheet) still wait for the PM or outside inputs |
| Traceability | 15 % | 95 | 92 | **92** | `// req:` everywhere; fixes cite review IDs; 13 FRs are tested but untagged |
| Security | 20 % | 95 | 70 | **84** | The blocker and two MAJOR findings are fixed; SEC-03, SEC-04 (rest), SEC-05 and SEC-10 are still open |
| Performance | 10 % | 90 | 85 | **85** | No national-scale or full-size run yet; cold start and login bursts are handled only by operating rules |
| Readability | 15 % | 90 | 87 | **87** | Unchanged |
| Standards | 10 % | 90 | 85 | **85** | Korean Javadoc gaps; no L3 checklist |
| Test coverage | 10 % | 95 | 85 | **88** | Tests added for every fix; still no axe-core or search load test |
| **Weighted** | | **90.25** | **82.35** | **85.05** | |

- The Sprint 7 self-score and the code review differ by 7.9 points, which is under the 10-point limit, so there is no self-rationalisation flag. Security differs by 25 points; the PM should note that the Sprint 7 security self-score was too high.
- The Skill 05 score is under 90, so **G3 cannot be approved yet**. The lowest dimensions are completeness, security, performance and standards. Round 2 targets security and standards first, because the team can fix those now; completeness and performance depend on the PM items in §5.

## 5. PM decisions and inputs needed

| # | Item | Why |
|---|---|---|
| P-1 | Run `sms_load-reset-password.sql` (synthetic users) | Unblocks the full-size load runs (S7-T01, S7-T12; QA C-1) and raises performance and completeness |
| P-2 | National-scale (DC) load test: before G3 or before production? | TEST-PLAN puts it before G3 (QA C-4, RISK-012) |
| P-3 | SEC-05: may any school assign another school's staff member by civil-servant code? | Accept the risk, or limit it (for example, ask the other school first) |
| P-4 | MN-10: login limit of 20 per minute per IP | At national scale, carrier NAT and shared school connections will hit it |
| P-5 | API-SCH-06 (school import) and API-STU-02 (student lookup) were not built | Build them, or drop them from phase 1 (QA C-3) |
| P-6 | Official score sheet, EXT-001, EXT-002, EXT-010, official report book; decision m-6 | Carried over since Sprint 5. **PM decision 2026-12-14: not needed now.** Out of the pilot scope; take it up again when official forms are needed |

## 6. Skill 05 DoD

- [x] Cross-validation with another vendor at least once (Codex, 2026-12-14)
- [x] No finding at or above CVSS 7.0 (CR-01 / SEC-01 fixed and tested)
- [x] Supply chain: SBOM generated; 0 banned licences
- [ ] 7-dimension Skill 05 re-evaluation ≥ 90 (now 85.05)
- [x] All reports written (QA, code review, security audit, cross-validation, verdict)
- [ ] PM approval: G3 release gate
