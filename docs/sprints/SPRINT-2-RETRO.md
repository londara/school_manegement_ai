# Sprint Retrospective — Sprint 2

> **Sprint**: 2 (weeks 7–8) · **Log**: [SPRINT-2-LOG.md](SPRINT-2-LOG.md) · **Plan**: [sprint-2-tasks.md](../design/sprint-2-tasks.md)
> **Written**: 2026-12-04 by team-leader (Claude) · **Status**: gate approved by PM 2026-12-07 (score 88)

---

## 1. Sprint summary

| Item | Value |
|---|---|
| Sprint | 2 (weeks 7–8), worked 2026-12-03 … 2026-12-04 |
| Planned tasks | 15 / implemented 15 / DoD waiting on CI 1 (T15: E2E + PostgreSQL tests run in CI only) |
| 7-dimension score | **88 / 100** (Sprint 1: 87) — below 90 → PM escalation |
| Tests | Backend 155 (93.3 % lines / 76.4 % branches) · frontend 172 (91.8 % / 82.6 %) · synthetic data 13 · E2E 11 (CI) |
| Blocks / escalations | Repository still not on GitHub (RA-1-03), so CI, PostgreSQL tests and E2E have never run |

## 2. Keep

- **Independent review before the gate.** A read-only reviewer that was given the code, not our conclusions, found a critical PostgreSQL-only bug (import checks without a transaction → row-level security hid everything) that 155 green H2 tests could not show. All 8 findings were fixed the same day.
- **Parallel screen agents with disjoint write scopes** (one folder + one message file each, shared groundwork done first): three screen areas built at once with zero merge conflicts.
- **Honest coverage**: measuring the new folders exposed 63 % branches; the gap was closed with real tests (172 now) and the gate raised to the plan's 80 / 70.
- **Checking test fixtures against the real code**: the hand-made E2E .xlsx was verified with the backend's own upload check and template reader before relying on CI.

## 3. Problems

| # | Problem | Effect | Root cause |
|---|---|---|---|
| P1 | H2 tests cannot see row-level security | A critical bug passed all tests; two more RLS-related bugs (duplicate codes across schools, system scope inside an open transaction) | No local PostgreSQL integration run of the API (sms_test needs a password only the PM has; CI never ran) |
| P2 | Coverage include list was not updated for new folders | Coverage looked fine (79 %) while new screens were untested | Coverage config is a hand-kept list |
| P3 | Background jobs only ran in the worker process | An import from the PC or CI would have waited forever | Process split was designed for servers only |
| P4 | Shell edits with `perl` / heredocs failed several times (delimiters, CRLF) | Lost time, one half-applied edit | Using shell substitutions for multi-line Java edits |

## 4. Try — action items

| ID | Action | Owner | Due | Where |
|---|---|---|---|---|
| RA-2-01 | Run the API integration tests against PostgreSQL (sms_test, app role `sms_app`) in CI, not only the SQL-level RLS tests — at least imports, students and classes | qa-engineer | Sprint 3 | `ci.yml` backend job, new `*PostgresIT` |
| RA-2-02 | Coverage: include `src/components/**` and `src/app/**` by pattern instead of a hand list | frontend-developer | Sprint 3 | `vitest.config.mts` |
| RA-2-03 | Every background job that writes data must use `recordResult` (idempotent retry) — add to the job checklist | backend-developer | Sprint 3 | ADR-007, code review checklist |
| RA-2-04 | Multi-line code edits with the Edit tool, not shell substitutions | Leader | now | working agreement |
| RA-1-03 (carried) | Create the GitHub repo, push, branch protection, first CI run | PM | Before Sprint 3 gate | ADR-008 §5 |
| RA-1-06 (carried) | Native-speaker review of Khmer texts (now also `messages/km/*.json`) | PM | Before pilot | `src/frontend/src/messages/` |

## 5. 7-dimension trend

| Dimension | Sprint 1 | Sprint 2 | Trend | Note |
|---|---|---|---|---|
| Completeness | 80 | 85 | ↑ | all tasks built; CI run pending |
| Traceability | 95 | 95 | = | |
| Security | 85 | 85 | = | CSRF + RLS fixes; RLS proof waits for CI; no virus scan |
| Performance | 75 | 80 | ↑ | review perf fixes, indexes; no load test |
| Readability | 90 | 90 | = | |
| Standards | 95 | 95 | = | |
| Test coverage | 90 | 90 | = | higher numbers, but PostgreSQL / E2E still CI-only |

## 6. DoD (Skill 04 §9)

- [x] Sprint tasks 100 % implemented (T15 CI run carried with RA-1-03)
- [ ] 7-dimension ≥ 90 — **88**, escalated to PM with the path to ≥ 90 (SPRINT-2-LOG)
- [ ] CI build + tests PASS — not run (no GitHub repo); all local checks pass
- [x] code-reviewer verdict — REJECT on first read; all 8 findings fixed and re-verified (155 / 172 tests green)
- [x] security: class S encryption, audited reads, CSRF fix, no secrets in source
- [x] Retro written with owners and dates
- [x] PM gate approval — approved 2026-12-07 at 88; CI run (RA-1-03) and PostgreSQL API tests (RA-2-01) carried into Sprint 3
