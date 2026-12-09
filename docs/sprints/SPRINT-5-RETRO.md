# Sprint Retrospective — Sprint 5

> **Sprint**: 5 (weeks 13–14) · **Log**: [SPRINT-5-LOG.md](SPRINT-5-LOG.md) · **Plan**: [sprint-5-tasks.md](../design/sprint-5-tasks.md)
> **Written**: 2026-12-09 by team-leader (Claude) · **Status**: waiting for the PM gate

---

## 1. Sprint summary

| Item | Value |
|---|---|
| Sprint | 5 (weeks 13–14), worked 2026-12-09 |
| Goal | The director publishes results; parents (and upper-secondary students) see only their own child's published results, attendance and report book on the phone and download the PDF; staff write comments, make report book PDFs and promote students at year end — **met**, except matching an official sheet and report book (S5-T12): E2E 10 goes from publishing to a parent downloading the PDF on Android, E2E 11 from the promotion preview to next year's places |
| Planned tasks | 13; 12 done, **S5-T12 blocked** (official filled score sheet, EXT-001, EXT-002, an official report book — PM inputs) and carried over |
| 7-dimension score | **90 / 100** (Sprint 4: 91) |
| Tests | Backend 250 (94.5 % lines / 79.6 % branches; H2, PostgreSQL row-level security, real Redis, real Chromium) · frontend 398 (94.2 % / 86.4 %) · E2E 9, 10, 11 on Android · k6 results day (150/s) · PDF jobs for 100 classes |
| Reviews | Code review **REJECT → all findings fixed or accepted** (2 high, 4 medium, 5 low); security review **approve with conditions**, nothing ≥ CVSS 7.0, both conditions fixed |
| Blocks / escalations | S5-T12 waits for the PM. Open PM decisions: `--no-sandbox` for the PDF worker (ADR-009), one next-year class per class at promotion vs. per student |

## 2. Keep

- **Family access in the database, not only in the code.** Row-level security for parents and students (published results only, own children only) meant the security review found no way past it; every family path also checks in the service, so H2 tests and PostgreSQL tests both prove it.
- **The load test ran early and found a real bug before CI did** (RA-4-04 done): the synthetic score sheets were dated in the future, so publishing would have failed for every class in CI. The results-day run at 3× peak stayed under 12 ms.
- **E2E on the real stack found what unit tests could not**: Redis evictions silently failed (async `UNLINK` on Redis 3.0, unawaited on Redis 8). A test against a real Redis now guards it, and CI runs it on Redis 8.
- **Two independent reviews were worth it.** They found two races (PDF with old marks, double family login), a cross-school account takeover path and a cross-feature gap (families after promotion) — none visible in a single screen or test.
- **Sprint 4 actions were done first** (RA-4-01, -03, -05, -06 in Part A; RA-4-04 in T11).

## 3. Problems

| # | Problem | Effect | Root cause |
|---|---|---|---|
| P1 | **A pushed migration was edited — twice** (V73 in Part A, V74 in T06) | Any database that ran them would fail Flyway's checksum check; caught by review, not by a tool | "Append to the newest migration" habit while the sprint's migration still felt unfinished; nothing in CI compares migrations with their first commit |
| P2 | Cache evictions never tested against a real Redis | Stale class lists (and other caches) on developer PCs for a whole TTL; a small window on servers | Tests use an in-memory cache; the developer PC runs Redis 3.0 (servers: 8), so the difference was invisible |
| P3 | Two races found only by review (PDF linked during a recalculation; two staff creating the same login) | A parent could have kept downloading a PDF with old marks; a spare working account | Check-then-act across transactions without a lock or a conditional write; no review question on lock order |
| P4 | Features built separately did not meet: promotion moved the family view to next year | Parents would have seen "no results" right when year results are published | Each task was tested on its own; no test crossed promotion → family view |
| P5 | Synthetic data dated in the future | Every publish in CI would have failed | The generator copied the test's calendar date without capping it at now |
| P6 | Load script stalled in setup (logged in again per job, then polled a job it could no longer read until the timeout) | One lost 20-minute run | Poll loop retried on 4xx instead of stopping |

## 4. Try — action items

| ID | Action | Owner | Due | Where |
|---|---|---|---|---|
| RA-5-01 | PDF jobs: read a class's report books in one batch instead of one by one (≈ 3 of the 4.7 s per class) if PDF queues grow | backend-developer | When the pilot's PDF queue time exceeds 10 min | `ReportBookPdfService` |
| RA-5-02 | ✅ **Done in T13**: CI fails when a committed migration (or seed) differs from its first commit; a change is always a new version | Leader | now | `.github/workflows/ci.yml` |
| RA-5-03 | Local Redis like the servers (Redis 7+/8 via Memurai or WSL) so developer PCs behave like production; until then `RedisCacheEvictionTest` runs locally against Redis 3.0 | PM (tool choice) + operations | Sprint 6 | `src/infra/local/windows/README.md` |
| RA-5-04 | Review checklist: every "check, then write" across statements names its lock or uses a conditional write (`where … is null`, `on conflict`), and every new lock order is written next to the code | code-reviewer | Sprint 6 | backend README §7 |
| RA-5-05 | Family screens: a year switch (last year's report books after the new year has started) | frontend-developer | Sprint 6 | `components/family` |
| RA-5-06 | Temporary passwords of new logins (staff, parents, students) expire, e.g. after 72 h, and can be re-issued | backend-developer + security-auditor | Before pilot (S7) | auth |
| RA-5-07 | One cross-feature E2E per sprint that follows a family through a staff action (publish, withdraw, promote) | qa-engineer | Sprint 6 | `src/frontend/e2e` |
| RA-4-07 → RA-5-08 (carried) | S5-T12: one official filled score sheet (anonymized), EXT-001 curriculum values, EXT-002 mention bands, an official report book | PM | Sprint 6 | sprint-5-tasks.md |
| RA-3-03 (carried) | Deploy ClamAV in the data center | PM + operations | Before pilot (S7) | RISK-022 |
| RA-1-06 (carried) | Native-speaker review of the Khmer texts (now also `family.json`, report book PDF) | PM | Before pilot | `src/frontend/src/messages/km/` |
| RA-2-04 (kept) | Multi-line edits only with the Edit tool (slipped once in T06 — the Dockerfile — and was fixed at once) | Leader | now | working agreement |

## 5. 7-dimension self-evaluation

| Dimension | Weight | Sprint 4 | Sprint 5 | Trend | Note |
|---|---|---|---|---|---|
| Completeness | 20 % | 85 | 85 | = | 12 / 13 tasks; T12 blocked by missing PM input, not by work |
| Traceability | 15 % | 95 | 95 | = | `// req:` on all new code; every finding, fix and decision logged with evidence |
| Security | 20 % | 90 | 90 | = | Family RLS + service checks; security review: no finding ≥ 7.0, F1/F2/F4 fixed; temporary-password expiry and ClamAV still open |
| Performance | 10 % | 95 | 95 | = | Results day at 3× peak: p95 ≤ 12 ms; PDF throughput measured and extrapolated |
| Readability | 15 % | 90 | 90 | = | Bilingual Javadoc; the reason for each fix in the code; load README section |
| Standards | 10 % | 90 | 85 | ↓ | Pushed migrations edited twice (P1) and one RA-2-04 slip; both fixed, CI check added |
| Test coverage | 10 % | 95 | 95 | = | Backend 94.5 / 79.6, frontend 94.2 / 86.4, E2E 9–11, real Redis and real Chromium in CI |
| **Weighted** | | **91** | **90** (90.25) | ↓ | ≥ 90 — no escalation |

Weighted: 0.20×85 + 0.15×95 + 0.20×90 + 0.10×95 + 0.15×90 + 0.10×85 + 0.10×95 = 90.25.

## 6. DoD (Skill 04 §9)

- [ ] Sprint tasks 100 % done or explicitly carried over — 12 / 13, **S5-T12 carried over** (waiting for the PM)
- [x] 7-dimension ≥ 90 — **90**
- [ ] CI build + tests PASS — Parts A and B (T04–T05) green; T06–T13 verified locally, **not committed / pushed yet** (needs PM approval)
- [x] code-reviewer verdict — REJECT, then every high / medium finding fixed and verified (tests + E2E on the rebuilt stack); low findings fixed or accepted with reasons
- [x] security-auditor — approve with conditions; conditions fixed (F1, F2, V74 → V75), F4 hardening done
- [x] Retro written with owners and dates
- [ ] PM gate approval
