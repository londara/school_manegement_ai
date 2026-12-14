# Standard Validation Report — 2026-12-14 (re-run 2)

> Skill 07, read-only, run from `/08-harness audit`. Checked at `a4d4132`, with a clean working tree.
> **Mode**: Project mode (primary) plus the Package inventory, as in the [first run](standard-validation-20261214.md).

## Summary

| Item | Value |
|---|---|
| Mode | Project (plus Package inventory) |
| Total | **90 / 100** (before: 86) |
| Verdict | **WARN** |
| Blocking issues (FAIL) | 0 |
| Warnings | 6 (before: 8) |

## Score

| Dimension | Before | Now | Basis |
|---|---|---|---|
| Completeness | 17 / 20 | **18** | QA report for rounds 2–3 added; `docs/.harness-state.yaml` exists. G3 is held by the PM pending P-1 |
| Traceability | 14 / 15 | **14** | `tools/trace-requirements.mjs` builds the requirement → code → test trace (86 % / 83 % of in-scope requirements). The committed CSV is one row behind the code, and CI does not regenerate it |
| Security | 17 / 20 | **18** | Codex round 2 done, security re-audit written, round 3 fixes (N3-01, N3-02) tested, SEC-10 signed. ADR-012 (L2 AI audit) and the single-approver acceptance are still unsigned |
| Performance / automation | 8 / 10 | **9** | CI green on all 6 jobs at `a4d4132`; Security and CodeQL green. The full-size load runs are still pending (P-1) |
| Readability / docs | 13 / 15 | **13** | The deliverables INDEX does not list the 6 reports added in round 3 |
| Standards | 9 / 10 | **9** | Counts unchanged and consistent (8 skills, 13 agents, 21 templates, 12 ADRs). All 203 backend files are tagged |
| Tests / verification | 8 / 10 | **9** | Cross-validation covers both rounds. Independent 7-dimension score 87.05 (< 90) |

## Findings

| Level | ID | Location | Finding | Recommended action | Change |
|---|---|---|---|---|---|
| WARN | VS-001 | `reviews/g3-report-release-1.md` | Independent re-evaluation 87.05 < 90. The PM held G3 until P-1 | Run P-1, then get an independent re-score | open |
| WARN | VS-002 | `docs/design/adr/ADR-012-l2-ai-audit-per-release.md:3` | The ADR that makes the per-release audit the L2 AI step is PROPOSED, not approved | The PM approves or rejects ADR-012 | improved: ADR written |
| WARN | VS-003 | `security/prod-gate-checklist.md` §3 | The single-approver risk acceptance is written but not signed (also N-05) | The PM signs or rejects it | improved: row written |
| WARN | VS-007 | `deliverables/04-implementation/requirements-code-trace.csv`, `.github/workflows/ci.yml` | The trace CSV is one row behind the code (round 3 tags), and nothing regenerates it | Regenerate it, and add a CI step that fails when the committed CSV differs | improved: generator added |
| WARN | VS-011 | `deliverables/INDEX.md` | **New.** Six round 3 documents are not indexed: `code-review-release-3`, `cross-validation-2`, `g3-report-release-1`, `security/audit-release-2`, `qa/test-report-release-2`, ADR-012 | Add the rows; Skill 06 DoD says INDEX and files match one-to-one | new |
| WARN | VS-012 | `docs/.harness-state.yaml:23-27` | **New.** `last_audit` still points to the first run (86) | Update it after this run (step A-6) | new |
| NOTE | VS-009 | `docs/design/adr/ADR-009/` | Sample folder next to the ADR files | Move to `docs/design/adr/assets/ADR-009/` | open |
| NOTE | VS-010 | frontend UI primitives | 25 untagged generated files | False positive | unchanged |

Resolved since the first run:
- **VS-004:** Codex cross-validation of round 2 (`reviews/cross-validation-2.md`).
- **VS-005:** the state file was created.
- **VS-006:** the e2e rerun passed, and every CI run since is green.
- **VS-008:** the QA report for rounds 2–3 was written.

## Gate Decision

- G1: passed (2026-12-03)
- G2: passed (2026-12-03)
- **G3: NO, not yet.** No FAIL. The PM decided on 2026-12-14 to hold G3 until P-1 (full-size load runs) has run and N3-02 is fixed. N3-02 is now fixed; P-1 is waiting for the PM.

## Notes

- This run changed nothing. It restored the trace CSV it regenerated for comparison.
- The total is 90, but warnings remain, so the verdict is WARN, not PASS.
