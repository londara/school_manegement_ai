# Deliverables INDEX — School Management System, Phase 1 (pilot)

> **Status**: **DRAFT, pending G3**. The PM chose on 2026-12-14 to assemble the deliverables before the release gate. Every row stays DRAFT until G3 is approved, and is then re-issued as APPROVED.
> **Format**: Markdown only (PM decision). Executive slides are Marp Markdown and can be exported to pptx or pdf later.
> **Retention**: permanent, in this git repository. A tag marks each approved set (`deliverables-v1.0` at G3).
> **Layout**: documents written for Skill 06 are in `deliverables/`. Documents from Skills 01–05 stay where they are and are linked here, so there is a single copy that can't drift.
> **Audiences**: pilot schools, operations, executives and investors, audit and security review.

## Index

| Category | Deliverable | File | Format | Audience | Date | Approver | Status |
|---|---|---|---|---|---|---|---|
| Planning | Project proposal | [PROJECT-PROPOSAL.md](../docs/planning/PROJECT-PROPOSAL.md) | md | PM, investors | 2026-12-03 | PM | APPROVED (G1) |
| Planning | Business requirements | [BUSINESS-REQUIREMENTS.md](../docs/planning/BUSINESS-REQUIREMENTS.md) | md | PM | 2026-12-03 | PM | APPROVED (G1) |
| Analysis | Requirements specification | [REQUIREMENTS-SPEC.md](../docs/requirements/REQUIREMENTS-SPEC.md) | md | everyone | 2026-12-03 | PM | APPROVED (G1) |
| Analysis | Use cases (11) | [use-cases/](../docs/requirements/use-cases/) | md | developers, QA | 2026-12-03 | PM | APPROVED (G1) |
| Analysis | Requirements matrix | [requirements-matrix.csv](../docs/requirements/requirements-matrix.csv) | csv | audit | 2026-12-03 | PM | APPROVED (G1) |
| Analysis | Open questions log | [questions-log.md](../docs/requirements/questions-log.md) | md | PM | ongoing | PM | Living document |
| Design | Development plan | [DEV-PLAN.md](../docs/design/DEV-PLAN.md) | md | PM, team leader | 2026-12-03 | PM | APPROVED (G2) |
| Design | Test plan | [TEST-PLAN.md](../docs/design/TEST-PLAN.md) | md | QA | 2026-12-03 | PM | APPROVED (G2) |
| Design | Architecture overview | [architecture-overview.md](../docs/design/architecture-overview.md) | md (Mermaid) | executives, new staff | 2026-12-03 | PM | APPROVED (G2) |
| Design | ADRs (ADR-001 … ADR-011) | [adr/](../docs/design/adr/) | md | architects | 2026-12-03 … | PM | APPROVED (each in its file) |
| Design | ADR-012 L2 AI audit per release | [ADR-012](../docs/design/adr/ADR-012-l2-ai-audit-per-release.md) | md | security, PM | 2026-12-14 | PM | APPROVED (PM, 2026-12-14) |
| Design | Threat model (STRIDE) | [threat-model.md](../docs/design/threat-model.md) | md | security | 2026-12-03 | PM | APPROVED (G2) |
| Design | Risk register | [risk-register.md](../docs/design/risk-register.md) | md | PM | ongoing | PM | Living document |
| Design | API requirements | [API_REQUIREMENTS.md](../docs/plans/API_REQUIREMENTS.md) | md | integration teams | v0.2 | — | Input to G2 (draft v0.2). The code and OpenAPI are now the reference |
| Design | Database design | [DATABASE_DESIGN.md](../docs/plans/DATABASE_DESIGN.md) | md | developers | v0.1 | — | Input to G2 (draft v0.1). The Flyway migrations are now the reference |
| Implementation | Source tree | git `dev` at `2055ec0`; tag `v1.0.0` at G3 | source | operations | 2026-12-14 | PM | DRAFT |
| Implementation | API specification (OpenAPI 3) | Generated from the code at `/v3/api-docs`, off by default (`src/backend/README.md` §3a) | json at runtime | integration teams | 2026-12-14 | PM | DRAFT |
| Implementation | Requirements ↔ code ↔ test trace | [TRACE.md](04-implementation/TRACE.md) · [requirements-code-trace.csv](04-implementation/requirements-code-trace.csv) | md + csv | audit | 2026-12-14 | PM | DRAFT |
| Implementation | Sprint summary (logs and retros) | [SPRINT-SUMMARY.md](04-implementation/SPRINT-SUMMARY.md) | md | PM, team leader | 2026-12-14 | PM | DRAFT |
| Implementation | Developer guides | [backend README](../src/backend/README.md) · [frontend README](../src/frontend/README.md) · [load tests](../src/infra/load/README.md) | md | developers | 2026-12 | — | Living documents |
| Validation | QA test reports | [round 1](../qa/test-report-release-1.md) · [rounds 2–3](../qa/test-report-release-2.md) | md | PM | 2026-12-14 | PM | DRAFT |
| Validation | Code reviews | [round 1](../reviews/code-review-release-1.md) · [round 2](../reviews/code-review-release-2.md) · [round 3, independent](../reviews/code-review-release-3.md) | md | developers | 2026-12-14 | PM | DRAFT |
| Validation | Security audits | [round 1](../security/audit-release-1.md) · [rounds 2–3](../security/audit-release-2.md) | md | security | 2026-12-14 | PM | DRAFT |
| Validation | Cross-validation (Codex, CVSS) | [round 1](../reviews/cross-validation-1.md) · [round 2](../reviews/cross-validation-2.md) | md | executives, security | 2026-12-14 | PM | DRAFT |
| Validation | Release verdicts | [round 1](../reviews/verdict-release-1.md) · [round 2](../reviews/verdict-release-2.md) | md | PM | 2026-12-14 | PM | DRAFT (G3 pending) |
| Validation | G3 release gate report | [g3-report-release-1.md](../reviews/g3-report-release-1.md) | md | PM | 2026-12-14 | PM | G3 ON HOLD (PM, 2026-12-14: until P-1) |
| Validation | Standard validation (Skill 07) | [run 1](../reviews/standard-validation-20261214.md) · [run 2](../reviews/standard-validation-20261214-r2.md) | md | PM, audit | 2026-12-14 | PM | DRAFT |
| Validation | Parity report | — | — | — | — | — | N/A (new build, not a migration) |
| Operations | Runbook | [RUNBOOK.md](06-ops/RUNBOOK.md) | md | operations | 2026-12-14 | PM | DRAFT |
| Operations | Cutover and rollback | [CUTOVER-ROLLBACK.md](06-ops/CUTOVER-ROLLBACK.md) | md | operations | 2026-12-14 | PM | DRAFT |
| Operations | Monitoring specification | [MONITORING.md](06-ops/MONITORING.md) · dashboard `src/infra/grafana/dashboards/backend-overview.json` | md + json | operations | 2026-12-14 | PM | DRAFT |
| Operations | Key rotation runbook | [runbook-key-rotation.md](../security/runbook-key-rotation.md) | md | operations, security | 2026-12-14 | PM | DRAFT |
| Operations | Prod-gate checklist (L3) | [prod-gate-checklist.md](../security/prod-gate-checklist.md) | md | PM, operations | 2026-12-14 | PM | DRAFT (sign before go-live) |
| Operations | Incident postmortems | — | — | — | — | — | None so far (template in `templates/`) |
| Executive | Executive summary (10 slides) | [EXEC-SUMMARY.md](07-executive/EXEC-SUMMARY.md) | md (Marp) | executives, investors | 2026-12-14 | PM | DRAFT |
| All | Glossary | [glossary.md](glossary.md) | md | everyone | 2026-12-14 | PM | DRAFT |

## Not included, and why

| Standard item | Reason |
|---|---|
| PDF, PPTX, DOCX and HWP copies | The PM chose Markdown only. `marp` can export the deck later |
| Detailed executive deck | One 10-slide summary was asked for |
| Pilot school user guide | Not selected. Worth writing before training in weeks 22–23 |
| Finance-sector items (Skill 06 §10) | Not a financial system. The personal-data handling is covered by ADR-004 and the threat model |

## Before these become APPROVED

1. G3 approved (see [verdict round 2](../reviews/verdict-release-2.md) §4).
2. QA report for round 2 added (Skill 07 VS-008).
3. The PM reviews each DRAFT row and marks it APPROVED with the date. Operations items are reviewed by whoever will run the system.
4. Tag the repository: `v1.0.0` and `deliverables-v1.0`.
