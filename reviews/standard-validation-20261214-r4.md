# Standard Validation Report — 2026-12-14 (run 4, after the "fix to 100%" round)

> Skill 07 run 4. Read-only: this run changes no code or documents. Project mode, because the repo has `docs/`, `src/`, the project deliverables and the applied harness (skills, hooks, the CI L2 jobs, the prod-gate checklist).
> Compare with [run 3](standard-validation-20261214-r3.md), which is left unchanged.
> Commits checked: `2e719fd`, `954fac7`, `53a1b75`. CI run 49243851805 on `53a1b75` passed all 6 jobs (backend, frontend, e2e, helm, migrations, testdata). Security and CodeQL passed on `954fac7`.

## Summary

| Item | Run 1 | Run 2 | Run 3 | **Run 4** |
|---|---|---|---|---|
| Mode | Project | Project | Project | **Project** |
| Total | 86 | 90 | 93 | **94 / 100** |
| Verdict | WARN | WARN | WARN | **WARN** |
| FAIL (blocking) | 0 | 0 | 0 | **0** |
| WARN | 8 | 6 | 2 | **4** |

## Score

| Dimension | Run 3 | **Run 4** | Evidence |
|---|---|---|---|
| Completeness | 18 / 20 | **19 / 20** | Every backlog finding from the G3 report's C-6 is fixed. SEC-06 has its anchor outside the database. Alert rules and an encrypted daily backup exist. Still missing: continuous WAL backup (RPO 5 min) and the full-size load runs (P-1) |
| Traceability | 15 / 15 | **15 / 15** | The trace CSV is regenerated and CI checks it. `NFR-OPS-BACKUP` now maps to `backup-cronjob.yaml` and `alerts.yaml`. New code carries `req:` comments |
| Security | 19 / 20 | **19 / 20** | No open finding at CVSS 7.0 or above. SEC-06 is fixed. N-05 is mitigated: the worker JVM is non-dumpable, tested on Linux in CI. The N-05 risk acceptance is still unsigned |
| Performance / automation | 9 / 10 | **9 / 10** | Alert rules are checked with `promtool` in CI, and the backup drill runs in CI. The P-1 full-size load runs have not run yet |
| Readability / docs | 14 / 15 | **13 / 15** | The monitoring guide, runbook §5–6, cutover plan, prod-gate checklist and backup README are up to date. But two documents still say that backups and alerts are not built (VS-013) |
| Standards | 9 / 10 | **9 / 10** | Conventional Commits, gitleaks L1 passed on every commit. The `docs/.harness-state.yaml` `last_audit` entry is still from run 1 (VS-012) |
| Tests / verification | 9 / 10 | **10 / 10** | New tests come with each fix. Linux-only tests (the PostgreSQL family lock, non-dumpable) run in CI. Alert unit tests. A real backup-and-restore drill compares all 54 tables (965 students) on every CI run |
| **Total** | **93** | **94** | |

> The 7-dimension score here is a level 3 measure (AI self-assessment). It is for reference only and blocks nothing (§3.0). The G3 bar is the **independent** re-score (VS-001).

## Findings

| Level | ID | Location | Finding | Recommended action |
|---|---|---|---|---|
| WARN | VS-001 | `reviews/code-review-release-3.md` (87.05); `reviews/g3-report-release-1.md:77` | The last independent 7-dimension score is 87.05 < 90, and it predates rounds 4 and 5. The PM put G3 on hold until P-1 | PM: run P-1. Then the k6 full-size runs, then an independent re-score |
| WARN | VS-012 | `docs/.harness-state.yaml:23-26` | `last_audit` still records run 1 (86, WARN) | Set it to run 4 (94, WARN) |
| WARN | VS-013 (new) | `deliverables/06-ops/RUNBOOK.md:8`; `deliverables/07-executive/EXEC-SUMMARY.md:20, 83, 105` | These still say backups and alerts are "not built", which contradicts RUNBOOK §6 and MONITORING §3 as updated in `954fac7` | Reword: backups and alert rules are built and tested in CI. Still open: continuous WAL backup, Alertmanager routing, the data-center cluster |
| WARN | VS-014 (new) | `docs/requirements/REQUIREMENTS-SPEC.md:261` (NFR-AVAIL-03, RPO ≤ 5 min); `deliverables/04-implementation/requirements-code-trace.csv:102` (0 code, 0 tests) | The daily backup gives RPO 24 h. This is recorded honestly (README, CUTOVER §3, RUNBOOK §6), but no decision says whether a Must requirement may be below target for the pilot | PM: accept a 24 h RPO for the 1–3 school pilot (prod-gate §3 risk acceptance), or require pgBackRest/WAL before go-live |
| NOTE | VS-015 (new) | `deliverables/04-implementation/requirements-code-trace.csv:113` | `NFR-OPS-BACKUP` shows 0 tests, because the restore drill is a CI workflow step (`.github/workflows/ci.yml`, "Backup and restore drill") and the trace tool reads only test sources | Optional: let the trace tool count `req:` tags in workflow files |
| NOTE | VS-016 (new) | `deliverables/INDEX.md:41-43` | The backup README (`src/infra/backup/README.md`), an operations document, is not in INDEX. It is linked from RUNBOOK §3.4 and §6 | Add it to the Operations row when INDEX is next updated |
| NOTE | VS-009 | — | ADR-009 sample folder (skipped by the PM in run 3) | Backlog |
| NOTE | VS-010 | — | False positive (unchanged from run 3) | — |
| — | N-05 | `security/prod-gate-checklist.md:42` | Mitigated, but the risk acceptance is still unsigned | PM at G3 |

### Exceptions and historical mentions (not findings)

- `security/audit-release-1.md:79` still says SEC-06 FAIL. This is a historical round 1 record, and its status is superseded by `security/audit-release-2.md` §2.
- `reviews/code-review-release-3.md` and `reviews/verdict-release-2.md` list N-05..N-10 and others as open. They are historical review records and are left unchanged by design.

## Immediate FAIL conditions (§3)

| Condition | Result |
|---|---|
| G1/G2/G3 gates missing | No. G1 and G2 approved; G3 defined and on hold |
| L1/L2/L3 security hooks missing | No. L1 gitleaks on every commit; L2 CI, Security and CodeQL green; L3 prod-gate checklist present |
| L2 AI audit passing as TODO | No. ADR-012 per-release audit; `security/audit-release-2.md` updated |
| Open defect at CVSS ≥ 7.0 | No |
| Secret-scan bypass without approval record | No |
| No approval policy for destructive work | No. The policy is unchanged |

## Gate Decision

- G1 entry: N-A (passed)
- G2 entry: N-A (passed)
- **G3 entry: NO.** There is no FAIL, but the PM's hold stands (decision B, 2026-12-14). Before G3:
  1. P-1 and the full-size load runs.
  2. An independent re-score of at least 90 (VS-001).
  3. The N-05 signature.
  4. A decision on the pilot RPO (VS-014).

## Notes

- The seed.yaml / bootstrap flow is not part of the current standard harness (unchanged).
- Fixing VS-012, VS-013 and VS-016 is a separate task (§5), for example through `/08-harness audit`.
