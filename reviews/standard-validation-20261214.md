# Standard Validation Report — 2026-12-14

> Skill 07, read-only. Checked against the files on `dev` at `2055ec0` plus the uncommitted `reviews/verdict-release-2.md`.
> **Mode**: Project mode (primary), plus a Package-mode inventory check. The repo holds both the harness assets (`.claude/`, `templates/`, `hooks/`, `scripts/`, `HARNESS-PROCESS-STANDARD.md`) and the applied project (`docs/`, `src/`). The next gate is G3, so the project state decides the verdict.

## Summary

| Item | Value |
|---|---|
| Mode | Project (plus Package inventory) |
| Total | **86 / 100** |
| Verdict | **WARN** |
| Blocking issues (FAIL) | 0 |
| Warnings | 8 |

## Score

| Dimension | Score | Basis |
|---|---|---|
| Completeness | 17 / 20 | All Skill 01–05 outputs exist: proposal, requirements and matrix, DEV-PLAN, TEST-PLAN, threat model, risk register, 11 ADRs, 7 sprint logs with retros, and the release reviews, audit, cross-validation and verdicts. Gaps: no `HARNESS-STATE` file; G3 not passed; the QA report covers round 1 only |
| Traceability | 14 / 15 | All 203 backend source files carry `// req:` or `// source:`. 135 of 160 frontend files are tagged; the other 25 are generated UI primitives and test helpers. The requirements matrix maps to use cases, APIs and tests, but not to code locations |
| Security | 17 / 20 | L1 gitleaks hook is installed, and a bypass needs an approval file. L2 runs on `dev` and `main`: gitleaks (checksum-verified), Trivy, SBOM, CodeQL, and dependency review with a licence deny list. No open finding at or above CVSS 7.0. L2 has no automated AI audit step, and L3 has a single approver |
| Performance / automation | 8 / 10 | CI has 6 jobs: backend, testdata, migrations, helm, frontend, e2e with axe-core and k6 smoke. No full-size or national-scale load run. One e2e k6 threshold failure on a slow runner (VS-006) |
| Readability / docs | 13 / 15 | Package counts agree everywhere (8 skills, 13 agents, 21 templates, 3 hooks, 2 scripts). `WORKFLOW-GUIDE.html` matches its Markdown (same commit). Small layout drift in `docs/design/adr/` |
| Standards | 9 / 10 | Every agent has `write_dirs` and `recommended_llm`. Every skill's lead and support agents exist. No retired aliases in active assets. A CI gate enforces Korean Javadoc. Commits follow Conventional Commits |
| Tests / verification | 8 / 10 | Backend 360 tests, frontend 473, plus testdata and E2E. JaCoCo gate at 80 % lines. Codex cross-validation done once (round 1). The Skill 05 7-dimension re-evaluation is 88.2, under 90 |

## Findings

| Level | ID | Location | Finding | Recommended action |
|---|---|---|---|---|
| WARN | VS-001 | `reviews/verdict-release-2.md` §3 | The Skill 05 re-evaluation is 88.2, under the 90 threshold. The round 2 author scored it, and no independent check has been done yet. The gap is in completeness and performance, and both depend on PM items P-1 and P-2 | Decide P-1 to P-4, run the full-size load tests, then run an independent re-evaluation |
| WARN | VS-002 | `.github/workflows/security.yml` | L2 has no automated AI security-audit step. The harness template (`hooks/ci-security-auditor.yml:163`) blocks when `HARNESS_AI_AUDIT_SCRIPT` is unset. The project instead runs the audit by hand with the security-auditor and code-reviewer agents for each release (`security/audit-release-1.md`, `reviews/code-review-release-2.md`). Nothing passes silently as TODO, so this is not a FAIL | Record the manual per-release audit as the L2 AI step in an ADR (ADR-008), or add a CI step |
| WARN | VS-003 | `security/prod-gate-checklist.md:4` | L3 has one approver (the PM). The standard asks for PM, information security and operations sign-off. This matches the project decision for a 1–3 school pilot with the PM as sole approver | Record it as a PM risk acceptance in the checklist §3, and add the security and operations roles before national rollout |
| WARN | VS-004 | `reviews/cross-validation-1.md` | Codex cross-validation ran once, on round 1. The round 2 fixes (session family lock, account-control rule, worker secrets) were reviewed only by Claude agents | Run a Codex pass on the round 2 diff before G3 |
| WARN | VS-005 | project root | No `HARNESS-STATE` file. Skill 08's step guidance depends on it | Create it from `templates/` with the current position (Skill 05, round 2, G3 pending) |
| WARN | VS-006 | CI run 49225482308, e2e job, `src/infra/load/results-day.js` | The k6 smoke failed the report-book threshold (p95 92.5 ms against a 50 ms limit). Every endpoint in that run was about 10 times slower than in run 49198060483, including endpoints no change touched, so the runner was slow. **The rerun passed** (book p95 8.9 ms), and CI is green on all 6 jobs at `2055ec0` | If it happens again, give the smoke a warm-up or a per-runner baseline instead of fixed 50 ms limits, so a slow runner does not fail the gate |
| WARN | VS-007 | `docs/requirements/requirements-matrix.csv` | 126 requirements map to use cases, APIs and verification, but not to code. The code-to-requirement direction exists only through `// req:` tags, and round 1 found 13 tested FRs with no tag | Generate a code column from the `// req:` tags (trace-mapper) and fill in the 13 gaps |
| WARN | VS-008 | `qa/` | Only `test-report-release-1.md` exists. Round 2 test results (E2E axe on 9 screens, new tests) appear only in the verdict | Add a short `qa/test-report-release-2.md` |
| NOTE | VS-009 | `docs/design/adr/ADR-009/` | A folder of PDF samples sits next to `ADR-009-pdf-khmer.md` with the same prefix. It is harmless, but ADR tools may expect only `ADR-NNN-*.md` files | Move it to `docs/design/adr/assets/ADR-009/` |
| NOTE | VS-010 | `src/frontend/src/components/ui/*`, `lib/utils.ts`, `test/*` | 25 files have no `// req:` tag | False positive: generated shadcn primitives and test helpers, not requirement code. No action |

No FAIL conditions:
- G1 approved 2026-12-03 and G2 approved 2026-12-03 (`docs/design/DEV-PLAN.md:146`, `:173`); G3 is defined.
- L1, L2 and L3 all exist.
- No open finding at or above CVSS 7.0.
- A secret-scan bypass needs an approval file (`hooks/pre-commit-gitleaks.sh:34-51`).
- Destructive actions need PM approval (Skill 04 §7, the standard §4.5).

## Gate Decision

- G1: passed (2026-12-03)
- G2: passed (2026-12-03)
- **G3: NO, not yet.** No FAIL blocks it, but Skill 05's DoD is not met: the re-evaluation is under 90 (VS-001) and PM approval is pending. Before G3: PM decisions P-1 to P-4, a Codex pass on round 2 (VS-004), and the L2/L3 risk acceptances (VS-002, VS-003).

## Notes

- seed.yaml and bootstrap generation are not part of the current harness flow. None is used here.
- Package mode: inventory and cross-document counts agree, all skill owners resolve to real agents, and the retired aliases `java-porter` and `parity-tester` appear only in Skill 07's own text, which names them as the thing to check for.
- This report changes no code or documents (Skill 07 §5). Fixes are separate work.
