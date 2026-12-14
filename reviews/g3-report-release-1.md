# G3 Release Gate Report — Phase 1 (pilot)

> **Date**: 2026-12-14 · **Branch**: `dev` · **Prepared by**: security-auditor (lead) with code-reviewer, qa-engineer, trace-mapper (Claude)
> **Decision by**: the PM (sole approver). This report does not approve anything. §6 is for the PM.

## 1. Summary

| | |
|---|---|
| Blocking findings (CVSS ≥ 7.0) | **0 open**. The only one ever found (CR-01, 8.8) was fixed in round 1 |
| MAJOR findings | **0 open**. N-01, N-02 (round 2) and N3-01 (round 3) are fixed, each with a test that fails on the old code |
| Independent 7-dimension score | **87.05** (code-reviewer, round 3, scored before the N3-01 fix). Threshold 90 |
| Author's score | 88.2 (round 2). The two differ by 1.15, under the 10-point limit, so there is no self-rationalisation flag |
| Cross-validation | Codex twice: round 1 (9 findings, none blocking) and round 2 (1 MEDIUM, fixed or accepted) |
| CI | All 6 jobs green on the round 3 code (run 49229200285); the final run after the N3-01 fix is in [§7](#7-evidence) |
| Full-size load runs | **Pending P-1**: the PM resets the synthetic users' password, then the runs go on the local PC |

**Recommendation**: **CONDITIONAL**. The release is secure enough for a 1–3 school pilot. The score stays under 90 mainly because of evidence that needs the PM (P-1) or infrastructure that doesn't exist yet (the data-center cluster, backups, alerts). The team can't close those alone.

## 2. Quality rounds

| Round | Verdict | Score | Key findings |
|---|---|---|---|
| 1 | REJECT, then fixed | 85.05 | CR-01 / SEC-01 (CVSS 8.8): a school admin could reset the director's password |
| 2 | CONDITIONAL | 86.00 (independent), 88.2 (author) | N-01 grace refresh revived revoked sessions; N-02 equal-rank and cross-school takeover |
| 3 | CONDITIONAL | 87.05 (independent) | N3-01 parallel guesses passed the lock after P-4 (fixed); CX-R2-01 (fixed or accepted) |

## 3. 7 dimensions (independent, round 3)

| Dimension | Weight | Score | Main gap |
|---|---|---|---|
| Completeness | 20 % | 85 | Full-size load runs (P-1); official MoEYS forms (P-6, PM decided 2026-12-14: not needed now, so no longer a gap); backups and alerts not built |
| Traceability | 15 % | 91 | 16 in-scope requirements are met outside the code (infrastructure, legal) and have no code tag |
| Security | 20 % | 84 | Scored with N3-01 open; it is now fixed. SEC-10 accepted to sign; N3-02 backlog |
| Performance | 10 % | 85 | No full-size or national-scale run yet |
| Readability | 15 % | 88 | |
| Standards | 10 % | 90 | |
| Test coverage | 10 % | 89 | Edge tests added for N3-01; the MN-01 rollback path is still untested |
| **Weighted** | | **87.05** | |

The reviewer's own projection after the round 3 fixes: about **89.15** with N3-01 fixed and SEC-10 recorded (both done), **about 90** once P-1 passes and N3-02 is fixed. These are projections, not a new score.

## 4. Skill 05 Definition of Done

| Item | State |
|---|---|
| Cross-validation by another vendor | ✅ Codex, rounds 1 and 2 |
| No finding at or above CVSS 7.0, or accepted | ✅ none open |
| Supply chain: SBOM, 0 banned licences, pinned images | ✅ |
| 7-dimension re-evaluation ≥ 90 | ❌ 87.05 independent (projected about 89, about 90 after P-1) |
| All reports written | ✅ QA rounds 1–2, code review rounds 1–3, security audits 1–2, cross-validation 1–2, verdicts, standard validation |
| PM approval of G3 | ⏳ §6 |

## 5. Conditions if G3 is approved now

| # | Condition | Owner | When |
|---|---|---|---|
| C-1 | Run the full-size load tests (P-1) and add the results to the QA report. A failure reopens G3 | PM (password reset), then the team | Before training (week 22) |
| C-2 | Sign the risk acceptances in `security/prod-gate-checklist.md` §3: SEC-10, VS-003 (single approver), N-05 (no Chromium sandbox). P-2 and P-3 are already decided | PM | With this decision |
| C-3 | Approve ADR-012 (L2 AI audit per release) | PM | With this decision |
| C-4 | Build backups (pgBackRest and a restore drill), alert rules and the data-center cluster ([RUNBOOK](../deliverables/06-ops/RUNBOOK.md) §6) | Team and operations | Before the first school goes live |
| C-5 | Tick all 14 prod-gate items | PM | Before the first school goes live |
| C-6 | Backlog (N3-02 fixed 2026-12-14): N3-05, N-06..N-10, SEC-06 anchor, CX-3-04, NT-01/03/04, MN-01 rollback test. **All fixed 2026-12-14**, together with the N-05 mitigation, alert rules and encrypted backups ([audit §2](../security/audit-release-2.md)) | Team | Done |

## 6. PM decision

Skill 05 §4 says that when both scores are under 90, the work goes back to Skill 04, unless the PM decides otherwise. The PM accepted escalations under 90 before, at the Sprint 1, 2 and 6 gates.

| Option | Meaning |
|---|---|
| A. Approve G3 with conditions C-1..C-6 | Training and launch preparation start. P-1 runs in parallel, and a failure reopens G3 |
| B. Hold G3 until P-1 has run and N3-02 is fixed | Round 4, then an independent re-score. About 1–2 days, mostly waiting for P-1 |
| C. Return to Skill 04 | Not recommended: no blocking or MAJOR finding is open |

| Decision | Date | PM | Notes |
|---|---|---|---|
| **B: hold G3** until P-1 (full-size load runs) has run and N3-02 is fixed, then an independent re-score | 2026-12-14 | PM | Signed now: SEC-10 risk acceptance. Later the same day (/08-harness audit): ADR-012 approved and VS-003 signed. Still open: N-05 |

## 7. Evidence

- Verdicts: [round 1](verdict-release-1.md), [round 2](verdict-release-2.md)
- Code reviews: [round 1](code-review-release-1.md), [round 2](code-review-release-2.md), [round 3, independent](code-review-release-3.md)
- Security: [audit 1](../security/audit-release-1.md), [audit 2](../security/audit-release-2.md), [prod-gate checklist](../security/prod-gate-checklist.md), [ADR-012](../docs/design/adr/ADR-012-l2-ai-audit-per-release.md)
- Cross-validation: [1](cross-validation-1.md), [2](cross-validation-2.md)
- QA: [round 1](../qa/test-report-release-1.md), [rounds 2–3](../qa/test-report-release-2.md)
- Standard validation: [Skill 07](standard-validation-20261214.md)
- Deliverables: [INDEX](../deliverables/INDEX.md)
- CI on `dev`: run 49229200285 green on the round 3 code; run 49230576592 on the N3-01 fix
