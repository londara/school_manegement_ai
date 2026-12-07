# Test Plan — School Management System

> **Version**: 1.0
> **Date**: 2026-12-03
> **Inputs**: [REQUIREMENTS-SPEC.md](../requirements/REQUIREMENTS-SPEC.md) (G1), [DEV-PLAN.md](DEV-PLAN.md), use cases UC-001..011
> **Status**: **APPROVED (G2)**, 2026-12-03

---

## 1. Test Strategy

### 1.1 Test Pyramid

```
        ┌──────────────┐
        │   E2E ~5%    │  Playwright: top 5 scenarios
       ┌┴──────────────┴┐
       │ Integration ~25%│  @SpringBootTest + H2 + local PostgreSQL test DB
      ┌┴─────────────────┴┐
      │    Unit ~70%       │  JUnit 5 + Mockito + H2 · Vitest
      └────────────────────┘
```

### 1.2 Test Types

| Type | Tools | Owner | When |
|---|---|---|---|
| Backend unit | JUnit 5, Mockito, AssertJ, **H2 in-memory (PostgreSQL mode)** for repository tests (CONST-TECH-04) | backend-developer | Every commit |
| Backend integration | `@SpringBootTest`, MockMvc, H2 for general flows; **local PostgreSQL test database `sms_test`** for PostgreSQL-only features (§2) | backend-developer + qa-engineer | Every PR |
| Frontend component | Vitest + Testing Library | frontend-developer | Every commit |
| Accessibility | axe-core (in Playwright) + Lighthouse — WCAG 2.1 AA | frontend-developer → QA | Every PR |
| E2E | Playwright (Chrome desktop + Android emulation) | qa-engineer | Every sprint + before G3 |
| Load | k6 (+ synthetic 10,000-school data set) | qa-engineer | End of Sprints 3, 5, 7; full at G3 |
| Security | gitleaks (pre-commit), CodeQL (SAST), Dependabot + Trivy (dependencies / images), CycloneDX SBOM + license check, OWASP ZAP baseline | security-auditor | Every PR / sprint |
| Contract | OpenAPI spec diff (springdoc) vs API_REQUIREMENTS | qa-engineer | Every PR |
| Parity | Not applicable (new system, no legacy) | — | — |

## 2. H2 and PostgreSQL

Unit tests use **H2** (PM decision). H2 cannot run these PostgreSQL features. The tests for them run on real PostgreSQL — a local test database `sms_test` (no Docker, PM decision 2026-12-03) — tagged `@Tag("postgres")`:

| Feature | Why it needs PostgreSQL | Tests |
|---|---|---|
| Partitioning by academic year | Partition pruning, composite keys | Repository tests for scores / attendance / results |
| Row-level security | School isolation (NFR-SEC-ACCESS) | One test per role: other school → no rows |
| `NULLS NOT DISTINCT` / partial unique indexes | One YEAR result, one ACTIVE enrollment | Duplicate insert must fail |
| pg_trgm Khmer search | FR-STU-005 | Search with real Khmer names |
| jsonb audit fields | ADR-005 | Audit content tests |
| Flyway migrations | Real DDL | Migrate empty DB → latest in CI |

> **Approved by the PM at G2 (2026-12-03):** H2 for unit tests plus PostgreSQL (Testcontainers) integration tests for the features above. **Changed 2026-12-03 (PM):** no Docker — Testcontainers replaced by the local `sms_test` database; the automatic schema-drift check is removed.

## 3. Coverage Targets

| Metric | Target |
|---|---|
| Line coverage (backend) | ≥ 80% |
| Branch coverage (backend) | ≥ 70% |
| Method coverage | ≥ 85% |
| Core domain (ranking, averages, mention, attendance rules, scope checks) | ≥ 95% |
| Frontend (components / hooks) | ≥ 70% lines |

Tools: JaCoCo (backend), Vitest coverage (frontend); reported in CI, PRs below target fail.

## 4. Seven-Dimension Self-Evaluation (Skill 04)

| Dimension | Weight | Criteria |
|---|---|---|
| Completeness | 20% | All sprint tasks done |
| Traceability | 15% | REQ / ADR / agent noted in code and PRs |
| Security | 20% | No hard-coded secrets, PII masked, hooks pass |
| Performance | 10% | NFR-PERF targets met in sprint load test |
| Readability | 15% | Javadoc / TSDoc, diagrams, consistent tables |
| Standards | 10% | Folder isolation, no missing ADR |
| Test coverage | 10% | §3 targets |

- Threshold: **90 / 100**; below → fix weakest dimension and re-run (max 5); then PM escalation.

## 5. Security Testing

| Level | Tools | When |
|---|---|---|
| L1 | gitleaks pre-commit | Every commit |
| L2 | security-auditor review + CodeQL + Dependabot / Trivy + SBOM / license check | Every PR |
| L3 | Production gate checklist (ZAP baseline, config review, secrets, backups) | Before each production deploy |

### OWASP Top 10

| ID | Item | How verified |
|---|---|---|
| A01 | Broken access control | Role / scope integration tests, RLS tests on PostgreSQL, E2E "other child → 404" |
| A02 | Cryptographic failures | Review of TLS, Argon2id, column encryption (ADR-004) |
| A03 | Injection | CodeQL, parameterized SQL review, XSS tests on names / announcements |
| A04 | Insecure design | Threat model review (threat-model.md) |
| A05 | Security misconfiguration | Helm / ingress review, ZAP headers check |
| A06 | Vulnerable components | Dependabot, Trivy, SBOM |
| A07 | Identification & auth failures | TC-001-* (lockout, rotation, reset codes) |
| A08 | Software & data integrity | Signed images, pinned lockfiles, audit hash chain |
| A09 | Logging & monitoring failures | Audit coverage tests, PII-in-log scan, alert test |
| A10 | SSRF | No user-controlled outbound URLs; CodeQL |

## 6. Load Test Scenarios (k6)

Normal targets come from the non-functional requirements. Peak tests run at **2× the target** for 10 minutes to show headroom.

| Scenario | Load (normal → peak 2×) | Duration | Pass criteria |
|---|---|---|---|
| Morning attendance | 100,000 teachers in 1 h (~30 saves/s avg, bursts) → 2× | 60 min | Writes p95 ≤ 300 ms, errors < 0.1% |
| Score entry month end | 100,000 teachers, score sheets → 2× | 30 min | p95 ≤ 300 ms |
| Report-book week | 1M parents online, ~35,000 req/s → 70,000 req/s peak | 30 min / 10 min | Cached p95 ≤ 50 ms, errors < 0.1% (normal) / < 1% (peak) |
| Ranking | 10,000 schools | Until done | ≤ 2 h |
| Telegram fan-out | 1M notices, mock Bot API | Until done | ≤ 30 msg/s per bot, no loss |

> Sprint load tests run on the staging cluster with scaled-down targets. The full national test runs on DC hardware sized for production before G3 (RISK-012).

## 7. E2E Top 5 (Playwright)

| # | Scenario | Use case |
|---|---|---|
| 1 | Teacher logs in on a phone and saves morning attendance (incl. retry) | UC-001, UC-004 |
| 2 | Teachers enter scores → director locks → calculates → publishes → PDF | UC-005 |
| 3 | Parent links Telegram (mock), gets absence alert, opens report book in Khmer with ០–៩ digits | UC-006 |
| 4 | Transfer between two schools keeps the same student and history | UC-007 |
| 5 | School setup: create school, users, curriculum, import students | UC-002, UC-003 |

## 8. Test Environments and Data

| Env | Purpose | Data |
|---|---|---|
| local | Developer PC (installed PostgreSQL 18, Redis 8 in WSL) | Fixtures |
| CI | GitHub Actions runners | H2 + PostgreSQL service (sms_test) |
| dev | Data center | Synthetic |
| staging | QA, E2E, load tests | **Synthetic 10,000-school data set** (generator in `src/infra/testdata`) |
| prod | Real use | Real |

> **Rule:** real student data never leaves production. Test data is generated (Khmer names from a generator, fake IDs).

## 9. Defect Handling

| Severity | CVSS | Handling |
|---|---|---|
| CRITICAL | ≥ 9.0 | Fix within 4 h |
| HIGH | 7.0–8.9 | Fix in the current sprint (blocks G3) |
| MEDIUM | 4.0–6.9 | Next sprint |
| LOW | < 4.0 | Backlog |

Functional defects: blocker / major fixed before sprint close; minor to backlog.

## 10. Deliverables

| Output | When | Format |
|---|---|---|
| Unit / integration results + coverage | Every CI run | JUnit XML + HTML |
| Sprint QA report | End of each sprint | md |
| Load test report | Sprints 3, 5, 7; G3 | md + graphs |
| Security audit report | Skill 05 | md |
| Cross-validation report | Skill 05 | md |

## 11. Domain-Specific Tests

| Test | Purpose |
|---|---|
| Ranking and averages | Known-answer tests: coefficients, semester ½ + ½, year ½ + ½, ties 1, 2, 2, 4 |
| Mention bands | Gaps / overlaps / not reaching 100 rejected |
| Attendance rules | 3-day rule, future dates, enrollment dates, once per day |
| Idempotency | Same key twice → one change |
| Scope isolation | Every role, every module: other school / child → 404 |
| Khmer digits | km output uses ០–៩ in UI, PDF, Telegram, errors; input accepts both |
| Retention jobs | Guardian contacts deleted after 1 year; student record kept |
| Audit | Every audited action writes one row; UPDATE / DELETE rejected |

---

**G2 Approval (Design Gate)**

| Date | Approver | Comment | Status |
|---|---|---|---|
| 2026-12-03 | PM | G2 approved; PostgreSQL integration tests approved | APPROVED |
| 2026-12-03 | QA lead (PM) | Approved by PM | APPROVED |
