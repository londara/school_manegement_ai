# Requirements ↔ Code ↔ Test Trace

> **Status**: **DRAFT, pending G3** · **Audience**: audit, PM · **Date**: 2026-12-14
> **Data**: [requirements-code-trace.csv](requirements-code-trace.csv), generated from the `req:` tags in `src/backend/src`, `src/frontend/src`, `src/frontend/e2e`, `src/infra` and `.github/workflows`, joined with [requirements-matrix.csv](../../docs/requirements/requirements-matrix.csv)
> **Columns**: `req_id, type, title, priority, status, code_files, test_files, code_refs, test_refs`. The two `_files` columns count the files; the two `_refs` columns list them.

## 1. Summary

| | Count |
|---|---|
| Requirements in the matrix | 126 |
| Out of scope (Won't: FR-AI-001..003, FR-WONT-001..007) | 10 |
| **In scope** | **116** |
| In scope with at least one tagged code file | **100** (86 %) |
| In scope with at least one tagged test | **96** (83 %) |

The other direction, code to requirement, is complete. All 203 backend source files carry a `// req:` or `// source:` tag. The only frontend files without one are the 25 generated UI primitives and test helpers.

## 2. In-scope requirements with no tagged code (16)

| Group | IDs | Why there is no code tag |
|---|---|---|
| Met by infrastructure or operations | NFR-AVAIL-01..03, NFR-OPS-BACKUP, NFR-OPS-MAINT, NFR-COMPAT-02 (CDN), CONST-TECH-02/05 | Met by the Helm chart, the hosting design (ADR-002) and procedures ([RUNBOOK](../06-ops/RUNBOOK.md)). Backups and alerting are not built yet (RUNBOOK §6) |
| Legal and planning constraints | CONST-LEGAL-01..03, CONST-DATA-01, CONST-PLAN-01 | Met by decisions and documents: data in Cambodia (ADR-002), the data agreement per school, the 6-month plan |
| Not yet verified | NFR-PERF-04 (search p95), NFR-SCALE-01 (1 M users) | Need the full-size and national-scale load runs (PM decisions P-1, P-2) |
| Could, not built | NFR-SEC-MFA | Phase 2 |

## 3. In-scope requirements with no tagged test

20 requirements: 12 of the 16 above (all but NFR-AVAIL-01..03 and NFR-OPS-MAINT, which have tests), plus NFR-PERF-05, NFR-SCALE-03, NFR-SCALE-05, NFR-USE-04, NFR-COMPAT-01, NFR-COMPAT-03, CONST-TECH-01 and CONST-TECH-03. These are architecture or UI properties (stateless backend, cache rules, shadcn/Tailwind, browser support, stack). They are checked by the load runs, the E2E runs on desktop and Android, and review, not by one unit test.

**Updated 2026-12-14 (round 3)**: the generator now expands lists like `FR-STU-006/007`, and tags were added for FR-OPS-003, NFR-OPS-DOC, NFR-COMPAT-03 and NFR-SEC-CHANNEL. That closed the earlier gaps for FR-AUTH-009, FR-STU-007, FR-PAR-004/005, NFR-SEC-CHANNEL, FR-OPS-003 and NFR-OPS-DOC.

## 4. How to regenerate

Run `node tools/trace-requirements.mjs` from the repo root. It reads `docs/requirements/requirements-matrix.csv`, walks the folders listed above, collects every ID after `req:` (ranges like `FR-ATT-001..004` are expanded), and writes the CSV. **Action**: run it in CI, like the Javadoc check, so the CSV can't go stale.
