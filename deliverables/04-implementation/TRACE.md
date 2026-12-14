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
| In scope with at least one tagged code file | **96** (83 %) |
| In scope with at least one tagged test | **86** (74 %) |

The other direction, code to requirement, is complete. All 203 backend source files carry a `// req:` or `// source:` tag. The only frontend files without one are the 25 generated UI primitives and test helpers.

## 2. In-scope requirements with no tagged code (20)

| Group | IDs | Why there is no code tag |
|---|---|---|
| Met by infrastructure or operations | NFR-AVAIL-01..03, NFR-OPS-BACKUP, NFR-OPS-MAINT, NFR-COMPAT-02 (CDN), CONST-TECH-02/03/05 | Met by the Helm chart, the hosting design (ADR-002) and procedures ([RUNBOOK](../06-ops/RUNBOOK.md)). Backups and alerting are not built yet (RUNBOOK §6) |
| Legal and planning constraints | CONST-LEGAL-01..03, CONST-DATA-01, CONST-PLAN-01 | Met by decisions and documents: data in Cambodia (ADR-002), the data agreement per school, the 6-month plan |
| Not yet verified | NFR-PERF-04 (search p95), NFR-SCALE-01 (1 M users) | Need the full-size and national-scale load runs (PM decisions P-1, P-2) |
| Built but tag missing | **FR-OPS-003** (health and metrics), **NFR-OPS-DOC** (OpenAPI), NFR-COMPAT-03 | The code exists (`/actuator/health`, `/actuator/prometheus`, `OpenApiConfig`), but nothing cites these IDs. **Tag them** |
| Could, not built | NFR-SEC-MFA | Phase 2 |

## 3. In-scope requirements with code but no tagged test

FR-AUTH-009 (language preference), FR-STU-007 (prior education import), FR-PAR-004 and FR-PAR-005 (Telegram commands and results message), NFR-PERF-05, NFR-SCALE-03/05, NFR-SEC-CHANNEL, NFR-USE-04, NFR-COMPAT-01, CONST-TECH-01.

Most of these are tested under other IDs. For example, E2E 12 covers the Telegram results message, and `PostgresApiIntegrationTest` and `HistoryIntegrationTest` cover the prior-education import (FR-STU-007). The tests just don't cite these IDs. **Action**: add the IDs to the existing tests' `// req:` lines, then run the generator again.

## 4. How to regenerate

Run `node tools/trace-requirements.mjs` from the repo root. It reads `docs/requirements/requirements-matrix.csv`, walks the folders listed above, collects every ID after `req:` (ranges like `FR-ATT-001..004` are expanded), and writes the CSV. **Action**: run it in CI, like the Javadoc check, so the CSV can't go stale.
