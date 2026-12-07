# ADR-003: Persistence, Partitioning and Caching

> **Status**: ACCEPTED (G2 approved 2026-12-03)
> **Date**: 2026-12-03
> **Author**: architect + data-model-designer (Claude)
> **Approver**: [PM name], PM
> **Related ADR**: ADR-001, ADR-002, ADR-004, ADR-007

---

## 1. Context

- **Background:** `scores` grows by ~300M rows a year; 1M parents read report books in the same week; 100,000 teachers save attendance between 7:00 and 8:00. The data model is in [DATABASE_DESIGN.md](../../plans/DATABASE_DESIGN.md).
- **Related requirements:** NFR-PERF-01..05, NFR-SCALE-01..05, CONST-DATA-01, CONST-TECH-04
- **Related risks:** RISK-014, RISK-017

## 2. Decision

> **One PostgreSQL database with large tables partitioned by academic year, scoped indexes, read replicas for reports, and Redis as a read-through cache with explicit invalidation after commit. Schema changes only through Flyway. Transactions are short and one per request or per sheet.**

### Main choices

1. **Migrations:** Flyway, versioned SQL files in `src/backend/src/main/resources/db/migration`. PostgreSQL-only DDL (partitions, RLS, pg_trgm, partial / `NULLS NOT DISTINCT` unique indexes) lives in migrations; a separate H2-compatible schema is used for unit tests (`db/h2`).
2. **Partitioning:** `scores`, `attendance_sessions`, `attendance_records`, `student_results` partitioned by `academic_year_id`; primary keys and unique indexes include it; every query filters by it.
3. **Fixes from the design review:**
   - unique indexes with nullable columns use `NULLS NOT DISTINCT` (`curriculum_subjects`, `student_results`);
   - foreign keys to partitioned tables are composite (`attendance_session_id, academic_year_id`);
   - `user_roles` has a CHECK that the scope matches the role;
   - score range / curriculum / lock checks are done in the service layer (one query per sheet), not per-row triggers.
4. **Access pattern:** JPA for simple aggregates; plain SQL (JdbcTemplate) for sheets, ranking, reports; batch loading (no N+1); keyset pagination.
5. **Transactions:** one transaction per request; attendance and score sheets saved in one transaction each; no transaction spans a remote call (Telegram, AI). Isolation: READ COMMITTED; optimistic locking via `version` columns.
6. **Read replicas:** reports, dashboards, history and published report books read from replicas (`@Transactional(readOnly = true)` routed by a routing DataSource).
7. **Redis cache:** keys `<domain>:v1:<scope ids>:<lang>`; TTLs per API §6.3; delete-after-commit (`TransactionSynchronization.afterCommit`); single-flight lock on rebuild; fall back to the database when Redis is down. Data being entered (attendance, scores) is never cached.
8. **Summary tables:** nightly job builds `report_*` tables for district / province / national dashboards.

## 3. Considered Alternatives

| # | Option | Pros | Cons | Chosen |
|---|---|---|---|---|
| A | **PostgreSQL partitioned + replicas + Redis** | Proven, simple, fits team skills | Needs careful indexes | **Yes** |
| B | Shard by province (Citus) now | Unlimited write scale | Complex for a pilot | Later option |
| C | Separate read store (Elasticsearch) | Fast search | Extra system, sync problems | No (pg_trgm enough) |

## 4. Consequences

- **Positive:** queries for the current year touch one partition; most parent reads never reach the database.
- **Negative:** two schema paths (PostgreSQL migrations, H2 test schema) must be kept in step — checked in CI by running integration tests on real PostgreSQL (TEST-PLAN).
- **Follow-up:** Sprint 1 creates the first migrations and the H2 test schema; a CI job compares both schemas' tables / columns.

## 5. Verification

| Item | How | When | Threshold |
|---|---|---|---|
| Query plans | `EXPLAIN ANALYZE` on top 20 queries with 10,000-school test data | Sprint 7 + G3 | No sequential scan on large tables |
| Cache hit rate | Redis metrics | Report-book week (load test) | ≥ 95% for published results |
| Schema drift | Code review of every migration: each `db/migration` change needs the same change in `db/h2` (automatic drift check removed with Docker, PM 2026-12-03) | Every PR | 0 differences |

---

**Approval**

| Date | Approver | Comment | Status |
|---|---|---|---|
| 2026-12-03 | PM | G2 approved | APPROVED |
