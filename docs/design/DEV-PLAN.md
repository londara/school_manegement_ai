# Development Plan — School Management System

> **Version**: 1.0
> **Date**: 2026-12-03
> **Inputs**: [REQUIREMENTS-SPEC.md](../requirements/REQUIREMENTS-SPEC.md) (G1 approved), [PROJECT-PROPOSAL.md](../planning/PROJECT-PROPOSAL.md)
> **Status**: **APPROVED (G2)**, 2026-12-03

---

## 1. Overview

| Item | Detail |
|---|---|
| Project | School Management System (Cambodian public schools), Phase 1 pilot |
| Duration | ~26 weeks from kickoff: weeks 1–4 planning (Skills 01–03), **weeks 5–18 build (7 sprints)**, 19–21 quality, 22–23 launch, 24–26 pilot support |
| Sprints | 7 × 2 weeks |
| Scope | 70 functional requirements in scope (51 Must, 16 Should, 3 Could; 10 Won't), 36 NFR, 10 constraints — every in-scope FR is assigned to an epic and sprint (§4.1) |
| Team | 6 people + AI agent teams (§5) |
| Standard | harness-standards v1.0 (Team-with-Leader) |
| Code | `src/backend`, `src/frontend`, `src/infra` |

## 2. Technology Stack ([ADR-001](adr/ADR-001-tech-stack.md))

| Area | Choice | ADR |
|---|---|---|
| Language / runtime | Java 25 LTS · TypeScript · Node.js LTS | ADR-001 |
| Backend | Spring Boot 4 (Web MVC + virtual threads, Security, Data JPA, Flyway) | ADR-001 |
| Frontend | Next.js (App Router) + shadcn/ui + Tailwind CSS, latest stable | ADR-001 |
| Database | PostgreSQL + PgBouncer, partitioned, RLS | ADR-003 |
| Cache / queue | Redis (cache, rate limits, idempotency, locks, Streams) | ADR-003, ADR-007 |
| Files | MinIO (S3-compatible) | ADR-002 |
| Build | **Maven** (wrapper `mvnw`), pnpm | ADR-001 (PM decision 2026-12-03: Maven instead of Gradle) |
| CI/CD | GitHub Actions | ADR-001 |
| Runtime platform | Docker + Kubernetes (k3s / RKE2) in a **Cambodian data center** | ADR-002 |
| Tests | JUnit 5 + **H2** (unit), local PostgreSQL test DB `sms_test` (DB-specific, no Docker), Vitest, Playwright, k6 | TEST-PLAN |

## 3. Architecture

See [architecture-overview.md](architecture-overview.md). Main parts:
- Next.js web app (role-based menus, phone-first teacher screens, Khmer / English, ០–៩ digits)
- Spring Boot **api** (REST `/api/v1`, Telegram webhook) and **worker** (jobs) from one modular code base
- PostgreSQL primary + replicas, Redis, MinIO, backups to a second Cambodian site
- Security and threats: [ADR-004](adr/ADR-004-security-personal-data.md), [ADR-005](adr/ADR-005-audit-logging.md), [ADR-006](adr/ADR-006-authentication-channels.md), [threat-model.md](threat-model.md)

## 4. Epics and Sprint Plan

### 4.1 Epics

| Epic | Requirements | Sprint(s) |
|---|---|---|
| E0 Foundation | Skeletons, CI/CD, infra, error catalog, i18n, observability, NFR-SEC-* base | 1 |
| E1 Identity & access | FR-AUTH-001..005, 007..009, FR-ADM-002/003 | 1 |
| E2 Organization & setup | FR-ADM-001, 004..008 | 1–2 |
| E3 Students & classes | FR-STU-001..005, 008, FR-CLS-001..004, 006 | 2 |
| E4 Jobs & files | FR-OPS-002, ADR-007 | 2 |
| E5 Attendance | FR-ATT-001..006 | 3 |
| E6 Scores & results | FR-SCO-001..005, FR-RES-001..003 | 4 |
| E7 Report books & parents | FR-RES-004/005, FR-PAR-002/003, FR-CLS-005 | 5 |
| E8 Telegram & communication | FR-AUTH-006, FR-PAR-001/004/005, FR-ATT-007, FR-COM-001..003 | 6 |
| E9 Reports, transfers, history | FR-RPT-001..005, FR-TRF-001..005, FR-STU-006/007, FR-RES-006 | 7 |
| E10 Operations & audit | FR-OPS-001/003, NFR-OPS-* | 1 (base) → 7 (views, retention, archive) |

### 4.2 Sprint Plan

| Sprint | Weeks | Scope | Done when |
|---|---|---|---|
| **Sprint 1** | 5–6 | E0, E1, E2 (schools, reference, locations) | Login → role menu works end to end on dev; CI green; FR-AUTH-001..005/007..009, FR-ADM-001/002/003/008 pass tests |
| Sprint 2 | 7–8 | E2 rest (staff, calendar, curriculum, mentions), E3, E4 | Import 300 students from Excel; enroll; teacher home screen |
| Sprint 3 | 9–10 | E5 | Teacher saves attendance on a phone in < 1 min; director daily status; first load test |
| Sprint 4 | 11–12 | E6 | Scores → lock → ranking (1, 2, 2, 4) → ranking list; known-answer tests |
| Sprint 5 | 13–14 | E7 | Publish → parent sees report book (web, PDF, Khmer digits); promotion |
| Sprint 6 | 15–16 | E8 | Telegram link, absence alerts, results notice, password reset by Telegram, announcements |
| Sprint 7 | 17–18 | E9, E10 rest | Dashboards, district export, transfers, history, audit views, retention jobs; full regression |
| Quality | 19–21 | Skill 05 | Security audit, cross-validation, national-scale load test, 7-dimension ≥ 90 → **G3** |
| Launch | 22–23 | Skill 06 | Training, data import at pilot schools, go-live |
| Pilot support | 24–26 | — | Fixes, KPI measurement |

### 4.3 Dependencies (sprint DAG)

```mermaid
flowchart LR
  S1[S1 Foundation + Auth + Schools] --> S2[S2 People + Classes + Jobs]
  S2 --> S3[S3 Attendance]
  S2 --> S4[S4 Scores + Results]
  S3 --> S5[S5 Report books + Parents]
  S4 --> S5
  S5 --> S6[S6 Telegram + Communication]
  S3 --> S6
  S5 --> S7[S7 Reports + Transfers + Ops]
  S6 --> S7
  S7 --> Q[Quality / G3]
```

**External inputs needed by sprint:** EXT-003 / EXT-004 (tracks, calendar) before S2 · EXT-001 / EXT-002 (max scores, mention bands) before S4 · EXT-010 (district forms) before S7 · EXT-011 (Khmer review) before G3 · data center contract before S7 · data agreement + legal check (RISK-020) before the pilot.

## 5. Teams (Team-with-Leader)

| Team | Members (agents) | Leader | Writes to |
|---|---|---|---|
| Build Team | backend-developer × 2, frontend-developer, adapter-builder (Telegram, Excel, PDF adapters), code-reviewer | team-leader (reports to PM) | `src/backend`, `src/frontend`, `src/infra` |
| Validation Team | qa-engineer, security-auditor, code-reviewer | security-auditor | `qa/`, `security/`, `reviews/` |
| Design / Docs Team | architect, data-model-designer, docs-writer, trace-mapper | architect | `docs/` |

The PM is the only person who approves. Teams organize their own internal work, and each team leader sends one consolidated report to the PM.

## 6. AI Model Assignment

| Agent | Model | Why |
|---|---|---|
| architect, security-auditor, code-reviewer, team-leader | Claude Opus 5.5 | Deep reasoning, security, review |
| backend-developer, frontend-developer, adapter-builder, qa-engineer, data-model-designer | Claude Sonnet 5.5 | Implementation and tests |
| docs-writer, trace-mapper (record keeping) | Claude Haiku 5.5 | Formatting and tables |
| Cross-validation (Skill 05) | Other vendor (e.g. Codex) | Avoid single-model bias |

## 7. People

| Role | Count | Main duty |
|---|---|---|
| PM | 1 | Approvals (G1–G3), school contacts, data center and legal follow-up |
| Backend developers | 2 | Review agent output, domain logic, one acts as **architect** |
| Frontend developers | 2 | UI, accessibility, Khmer UX |
| QA | 1 | Test plan, E2E, load tests |
| AI agents | ~12 | Implementation, tests, reviews, docs |

## 8. Risks

See [risk-register.md](risk-register.md) (20 risks). Top 3:
1. **RISK-001**: school rule values late. Rules are settings, and the values are collected per sprint.
2. **RISK-012**: data center capacity for national scale. Size the capacity and run the load test before the province rollout.
3. **RISK-013**: self-run data services. Mitigated with operators, infrastructure as code, runbooks and restore drills.

## 9. Quality Targets

| Metric | Target |
|---|---|
| Line coverage / branch coverage | ≥ 80% / ≥ 70% |
| 7-dimension self-evaluation | ≥ 90 |
| CVSS ≥ 7.0 defects | 0 at G3 |
| ADRs | 7 now; every design change gets an ADR |
| E2E top 5 | 100% pass at G3 |

## 10. Gates and Reporting

| Gate | When | Approver | Evidence |
|---|---|---|---|
| G1 Analysis | Skill 02 done | PM | REQUIREMENTS-SPEC.md ✅ approved 2026-12-03 |
| **G2 Design** | Skill 03 done | PM (also signs as architect) | This plan, TEST-PLAN, architecture, threat model, ADR-001..007, risk register, Sprint 1 tasks |
| Sprint gate | End of each sprint | PM | Sprint log + QA report + 7-dimension score |
| G3 Release | Skill 05 done | PM | All verification reports |

## 11. Release and Rollback

- Blue-green or rolling deploys on Kubernetes, with a one-command rollback to the previous image.
- Flyway migrations are backward-compatible: expand first, contract in a later release. The previous app version keeps working on the new schema.
- No legacy system is replaced. Schools keep their paper registers during the first pilot month as a fallback.

## 12. Personal Data and Compliance

| Item | Applies | Notes |
|---|---|---|
| Cambodian personal data rules | Y | ADR-004; legal check before pilot (RISK-020) |
| Sensitive field encryption | Y | AES-256-GCM column encryption (ADR-004) |
| Key management | Y | Vault / encrypted secrets, rotation (ADR-004) |
| Audit log | Y | 5 years, append-only, hash chain (ADR-005) |
| Financial regulation / PCI | N | No payments |

---

**G2 Approval (Design Gate)**

| Date | Approver | Comment | Status |
|---|---|---|---|
| 2026-12-03 | PM | G2 approved | APPROVED |
| 2026-12-03 | Architect (PM) | G2 approved | APPROVED |
