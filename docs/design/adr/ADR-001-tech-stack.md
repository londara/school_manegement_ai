# ADR-001: Technology Stack

> **Status**: ACCEPTED (G2 approved 2026-12-03)
> **Date**: 2026-12-03
> **Author**: architect (Claude) with the PM
> **Approver**: [PM name], PM
> **Related ADR**: ADR-002 (hosting), ADR-003 (persistence and caching)

---

## 1. Context

- **Background:** a national-scale school management system (10,000+ schools, ~7M accounts, up to 1M users online at once) with a 1–3 school pilot first. The PM fixed the main stack early (Skill 01 / Skill 02); this ADR records the comparison the harness requires and the final versions.
- **Related requirements:** CONST-TECH-01..04, NFR-PERF-*, NFR-SCALE-*, NFR-SEC-*, NFR-USE-04
- **Related risks:** RISK-015 (new major versions), RISK-014 (H2 vs PostgreSQL)
- **Pressure:** Spring Boot 3.x free security support ends before the build starts (found in Skill 03) → backend versions changed to Spring Boot 4 / Java 25 (PM decision 2026-12-03).

## 2. Decision

> **Backend: Spring Boot 4 on Java 25 (LTS). Frontend: Next.js (App Router) with shadcn/ui and Tailwind CSS, TypeScript, latest stable versions. Data: PostgreSQL + Redis. CI/CD: GitHub Actions. Unit tests on H2.**

### Main choices

| Area | Choice | Notes |
|---|---|---|
| Language / runtime | Java 25 LTS (backend), TypeScript (frontend), Node.js LTS (Next.js runtime) | Virtual threads for high concurrency |
| Backend framework | Spring Boot 4: Spring Web MVC, Spring Security, Spring Data JPA + JdbcTemplate / jOOQ-style SQL for heavy queries, Bean Validation, Flyway | MVC + virtual threads instead of WebFlux (simpler, same throughput for I/O) |
| Frontend | Next.js (App Router, Server Components) + shadcn/ui + Tailwind CSS + next-intl (km / en) + TanStack Query + React Hook Form + Zod | Khmer digits via a shared number-format helper (NFR-USE-05) |
| Database | PostgreSQL (latest stable major) + PgBouncer | Partitioning, RLS, pg_trgm (ADR-003) |
| Cache / queue / locks | Redis (latest stable) | Cache, rate limits, idempotency keys, distributed locks, Redis Streams job queue (ADR-007) |
| Object storage | S3-compatible (MinIO, self-hosted) | PDFs, imports (ADR-002) |
| Build | **Maven** (wrapper `mvnw`, Maven 3.9.16) backend; pnpm frontend | PM decision 2026-12-03 (replaces Gradle). Maven does not download JDKs, so the build needs JDK 25 installed (`JAVA_HOME`) |
| CI/CD | GitHub Actions | CodeQL, Dependabot, gitleaks, Trivy, SBOM |
| Containers | Docker images; Kubernetes (k3s / RKE2) in the data center | ADR-002 |
| Observability | Micrometer + Prometheus + Grafana, OpenTelemetry tracing, Loki for logs | |
| Tests | JUnit 5, Mockito, **H2** (unit, CONST-TECH-04), local PostgreSQL test database `sms_test` (DB-specific integration tests, no Docker — PM decision 2026-12-03; see TEST-PLAN), Vitest + Testing Library, Playwright, k6 | |

> Exact version numbers are checked and pinned when the skeleton is created (Sprint 1, task S1-T01 / S1-T02), using the newest stable releases at that time.

## 3. Considered Alternatives

| # | Option | Pros | Cons | Chosen |
|---|---|---|---|---|
| A | **Spring Boot 4 / Java 25 + Next.js** | Team strong in both; mature security; strong typing; virtual threads; very good PostgreSQL tooling; long-term support | Two languages; JVM memory use | **Yes** |
| B | NestJS (Node / TypeScript) + Next.js | One language; team knows TS | Ranking / PDF jobs are CPU-heavy (single-thread event loop); npm supply-chain risk; weaker transaction tooling | No |
| C | Django (Python) + Next.js | Fast CRUD, admin panel | Team not experienced; lower throughput for 35,000 req/s; GIL for CPU jobs | No |
| A′ | Spring Boot 3 / Java 21 (as first written) | Very mature | Free security support ends before build | No (replaced by A) |

### Score

| Dimension | Weight | A | B | C |
|---|---|---|---|---|
| Team experience | 25% | 9 | 8 | 5 |
| Ecosystem / community | 15% | 9 | 8 | 8 |
| License / cost | 15% | 9 | 9 | 9 |
| Performance vs NFR | 15% | 9 | 7 | 6 |
| Security (history, tooling) | 15% | 9 | 7 | 8 |
| Operations / monitoring | 15% | 9 | 7 | 7 |
| **Weighted total** | | **9.00** | **7.70** | **6.95** |

> A leads B by 14.4% (≥ 10%), so the harness does not require an extra tie-break decision. The PM had already chosen A.

## 4. Consequences

### 4.1 Positive
- Long free support for both Spring Boot 4 and Java 25 through the pilot and national rollout.
- Virtual threads let each backend pod handle many concurrent requests with simple blocking code.
- shadcn/ui gives owned, accessible components that the team can style for Khmer text.

### 4.2 Negative / costs
- Spring Boot 4 is a new major line: some third-party libraries may lag (RISK-015).
- Two runtimes (JVM + Node.js) to build, scan and operate.
- H2 cannot run PostgreSQL-only features → integration tests on real PostgreSQL are needed (TEST-PLAN §2).

### 4.3 Follow-up
- [x] S1-T01 (2026-12-03): backend created with **Spring Boot 4.2.0**, **Java 25** (Temurin 25.0.5.1 LTS), **Maven 3.9.16** (wrapper), JaCoCo 0.8.16, PostgreSQL 18.7, Redis 8.12.0, PgBouncer 1.26.1. PostgreSQL 18 chosen over the brand-new 19.0 for stability; revisit at the first 19.x patch release.
- [ ] S1-T02: create the frontend skeleton with the newest stable Next.js, Tailwind CSS, shadcn/ui; record versions here.
- [ ] Check every library for Spring Boot 4 compatibility before adding it.

## 5. Verification / Monitoring

| Item | How measured | When | Threshold |
|---|---|---|---|
| Framework support status | Release / support pages | Every quarter | No component without free security support |
| Vulnerable dependencies | Dependabot + Trivy + CodeQL | Every PR | 0 HIGH / CRITICAL open |
| Performance | k6 load test | End of each sprint from Sprint 3; full at G3 | NFR-PERF-01..05 |

## 6. References

- Requirements: CONST-TECH-01..04, NFR-PERF-*, NFR-SCALE-*
- ADRs: ADR-002, ADR-003, ADR-007
- Code: `src/backend`, `src/frontend`

---

## Change History

| Date | Version | Change | Author |
|---|---|---|---|
| 2026-12-03 | 1.0 | First version; Spring Boot 3 / Java 21 replaced by Spring Boot 4 / Java 25 | architect (Claude) |

---

**Approval**

| Date | Approver | Comment | Status |
|---|---|---|---|
| 2026-12-03 | PM | G2 approved | APPROVED |
