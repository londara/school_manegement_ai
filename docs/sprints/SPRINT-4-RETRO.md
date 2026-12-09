# Sprint Retrospective — Sprint 4

> **Sprint**: 4 (weeks 11–12) · **Log**: [SPRINT-4-LOG.md](SPRINT-4-LOG.md) · **Plan**: [sprint-4-tasks.md](../design/sprint-4-tasks.md)
> **Written**: 2026-12-08 by team-leader (Claude) · **Status**: gate approved by PM 2026-12-09 (score 91)

---

## 1. Sprint summary

| Item | Value |
|---|---|
| Sprint | 4 (weeks 11–12), worked 2026-12-08 |
| Goal | A teacher enters a class's scores on one sheet; the director sees what is complete, locks the test for the school, calculates results and sees the ranking list with ties — **met** for everything except matching an official sheet: E2E 9 on Android goes from score entry through lock and calculation to a shared rank |
| Planned tasks | 11; 10 done, **S4-T10 blocked** (official filled score sheet, EXT-001, EXT-002 from the PM) and carried over |
| 7-dimension score | **91 / 100** (Sprint 3: 91) |
| Tests | Backend 228 (94.2 % lines / 79.0 % branches, H2 + PostgreSQL) · frontend 370 (95.1 % / 87.7 %) · E2E 8 and 9 on Android · k6 month-end score entry · calculation timing for 100 schools |
| Blocks / escalations | S4-T10 waits for the PM. One product decision open: YEAR results when a semester has no tests |

## 2. Keep

- **Defence in depth for the lock.** The service checks the lock, and a database trigger refuses any score change in a locked test, so BR-034 still holds if a later code path forgets the check. The trigger message is recognised even inside a JDBC batch.
- **The load test found real problems again.** It found four: a missing index on a sheet's scores, an audit chain lookup that read the whole day, one statement per score row, and a job worker that idled while jobs waited. Each fix was proven by a new run (save p95 622 → 30 ms; 100 calculations 12.6 → 3.9 s).
- **E2E on the full flow found a real bug.** After locking, the director's screen jumped to the next open test. No unit test showed this, because each screen was right on its own.
- **A flaky test was tracked down, not retried away.** A job that stayed QUEUED was traced to sub-microsecond rounding between Java and PostgreSQL. A test now proves the cause and the fix.
- **Sprint 3 actions were done first.** RA-3-01 (server-date build rule) and RA-3-02 / RA-3-07 (review checklist) were finished in Part A.

## 3. Problems

| # | Problem | Effect | Root cause |
|---|---|---|---|
| P1 | Indexes for the main read paths (a sheet's scores, the audit chain link) were missing until the load test | Save p95 was 622 ms at 28/s, and the pool ran out at 85/s. At national scale this would have grown all month | Index needs were not checked against each query when V70 was written. The audit lookup had been slow since Sprint 1, but no earlier test had enough rows |
| P2 | The load test ran only in Part D, after the screens were finished | The indexes and the worker fix came late in the sprint | The plan puts load testing in the last part |
| P3 | The director's screen chose "the first open test" again after every change | Locking moved the screen to another test; *Calculate* would have used the wrong one | A default chosen from data that the user's own action changes |
| P4 | Times in Java (100 ns) and PostgreSQL (1 µs) were rounded differently | Flaky tests; in production a job could wait one extra poll (1 s) | `AuditService` already truncated, but `JobRepository` did not. There is no shared helper |
| P5 | The first k6 "prepare" scenario created new virtual users instead of reusing them | 10,619 failed logins on teachers that do not exist; the run measured nothing | Assumed k6 reuses VUs across scenarios. Caught because the script fails when logins fail (RA-3-07) |
| P6 | A YEAR calculation reports success with 0 students when a semester has no tests | A director could think the year is done | The rule for an incomplete year was never decided |

## 4. Try — action items

| ID | Action | Owner | Due | Where |
|---|---|---|---|---|
| RA-4-01 | Every new migration lists the queries it serves. Each `where` / `order by` on a large table needs an index named in the migration or a note why not. The review checks `EXPLAIN` on PostgreSQL for new hot queries | backend-developer + code-reviewer | Sprint 5 | backend README §7 checklist |
| RA-4-02 | Later indexes on big partitioned tables (scores, attendance, audit_logs): `CREATE INDEX … ON ONLY` the parent, `CONCURRENTLY` per partition, then `ATTACH` (no lock on every partition at national scale) | backend-developer | Before the first production migration after the pilot | migration guide / ADR-003 note |
| RA-4-03 | Audit `created_at` comes from the app clock. Clock skew between API pods could reorder a school's chain. Decide: database time inside the chain lock, or a sequence per chain | architect | Sprint 5 | ADR-006 |
| RA-4-04 | Run the k6 script of each new hot path as soon as its API exists (Part B), not only in the QA part | qa-engineer | Sprint 5 | sprint plan template |
| RA-4-05 | One helper for "now as the database stores it" (truncated to microseconds), used by the jobs, audit and any new time column | backend-developer | Sprint 5 | `kh.sms.shared` |
| RA-4-06 | ~~PM decision on YEAR results with a semester without tests~~ **Decided 2026-12-09: refuse until every semester has a locked test** (built in S5-T08) | PM | Before Sprint 5 | SPRINT-4-LOG "Open point" |
| RA-4-07 (carried) | S4-T10: one official filled score sheet (anonymized), EXT-001 curriculum values, EXT-002 mention bands | PM | Sprint 5 | sprint-4-tasks.md |
| RA-3-03 (carried) | Deploy ClamAV in the data center | PM + operations | Before pilot (S7) | RISK-022 |
| RA-3-04 (carried) | Staging load test (60 min normal, 10 min 2×), now also score entry and calculation with the official curriculum | qa-engineer | Sprint 5 | `src/infra/load/` |
| RA-2-04 (kept) | Multi-line edits only with the Edit tool; Node scripts use `split/join`, never `replace()` with `$` patterns | Leader | now | working agreement |
| RA-1-06 (carried) | Native-speaker review of the Khmer texts (now also `scores.json`) | PM | Before pilot | `src/frontend/src/messages/km/` |

## 5. 7-dimension self-evaluation

| Dimension | Weight | Sprint 3 | Sprint 4 | Trend | Note |
|---|---|---|---|---|---|
| Completeness | 20 % | 90 | 85 | ↓ | 10 / 11 tasks. T10 is blocked by missing input, not by work; the calculator's known-answer cases are covered by the Part B tests |
| Traceability | 15 % | 95 | 95 | = | `// req:` on all new code; each task, finding and fix logged with evidence |
| Security | 20 % | 90 | 90 | = | Lock enforced in the database; RLS on all score tables, tested on PostgreSQL; unlock needs a reason and is audited. ClamAV still not deployed |
| Performance | 10 % | 90 | 95 | ↑ | Save p95 30 ms at 85/s; calculation ≈ 65 min estimated for 10,000 schools (limit 2 h); 4 fixes proven by runs |
| Readability | 15 % | 90 | 90 | = | Bilingual Javadoc; load README; the reason for each fix is in the code comments |
| Standards | 10 % | 90 | 90 | = | No directory or ADR slips; RA-2-04 followed |
| Test coverage | 10 % | 95 | 95 | = | Backend 94.2 / 79.0, frontend 95.1 / 87.7, E2E 8 + 9, PostgreSQL trigger tested with a real JDBC batch |
| **Weighted** | | **91** | **91** (90.75) | = | ≥ 90 — no escalation |

Weighted: 0.20×85 + 0.15×95 + 0.20×90 + 0.10×95 + 0.15×90 + 0.10×90 + 0.10×95 = 90.75.

## 6. DoD (Skill 04 §9)

- [ ] Sprint tasks 100 % done or explicitly carried over — 10 / 11, **S4-T10 carried over** (waiting for the PM)
- [x] 7-dimension ≥ 90 — **91**
- [ ] CI build + tests PASS — Parts A and B green; Part C pushed to `dev`; Part D not pushed yet
- [x] code-reviewer verdict — **APPROVE** (no blocker or major); findings 1, 3 and 4 fixed, 2 and 7 recorded as RA-4-02 / RA-4-03
- [x] security: lock in the database, RLS on PostgreSQL, audited unlock with a reason, no secrets in source
- [x] Retro written with owners and dates
- [x] PM gate approval — approved 2026-12-09 at 91
