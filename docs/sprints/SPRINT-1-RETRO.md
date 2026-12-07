# Sprint Retrospective — Sprint 1

> **Skill**: `04-implement` (end of Sprint 1)
> **Participants**: PM + team-leader (Claude) + support-agent summaries
> **Principle**: blameless — we improve the process, we do not blame people or agents.

---

## 1. Sprint summary

| Item | Value |
|---|---|
| Sprint | 1 (weeks 5–6), worked 2026-12-03 |
| Planned tasks | 19 / implemented 19 / DoD waiting on outside steps 3 (T04, T17, T19) |
| 7-dimension score | **87 / 100** (first sprint, no previous value) — below 90 → PM escalation |
| Blocks / escalations | No Docker on the PC; MinIO images discontinued; repository not on GitHub yet; no dev cluster |

## 2. Keep

- One flow task per piece of work, status 진행 → 완료, comments only for problems (PM rule).
- Verify on the real local stack (PostgreSQL 18 + Windows Redis), not only with tests.
- Frontend texts taken from the message files in tests, so Khmer and English stay in sync (155 keys each).
- Pin everything: Action SHAs, exact npm versions, checksums for downloaded tools.

## 3. Problems

- Flyway migration numbered V6 below the applied V60 → failed validation; fixed by renaming to V61.
- Environment surprises found late: no Docker, Redis 3.0, JDK 17 on PATH, no Python, no Helm.
- Some DoDs depend on infrastructure that did not exist (GitHub repo, dev cluster), so the sprint cannot be fully closed by the team alone.
- shadcn generated code failed the React 19 lint rule (`use-mobile`); a test wrapper missed providers the real app has.

## 4. Try — action items

| ID | Action | Owner | Due | Where |
|---|---|---|---|---|
| RA-1-01 | New migrations must use the next number above the highest applied one; add a CI check that fails on a lower number | Leader | Sprint 2 | `ci.yml` + DEV-PLAN |
| RA-1-02 | Check the developer environment (Docker, JDK, Redis, Python, Helm) at Sprint start, not mid-task | Leader | Sprint 2 start | Skill 04 §2 checklist |
| RA-1-03 | Create the GitHub repo, push, turn on branch protection; then rerun the self-evaluation | PM | Before Sprint 2 | ADR-008 §5 |
| RA-1-04 | Move Flyway to a Helm pre-upgrade Job so api pods only hold `sms_app` | backend-developer | Sprint 2 | ADR-008 #8 |
| RA-1-05 | Decide the MinIO replacement and the job queue on Redis 8 | PM + architect | Before Sprint 2 | ADR-002 / ADR-007 |
| RA-1-06 | Native-speaker review of the Khmer UI texts | PM | Before pilot | `src/frontend/src/messages/km.json` |

## 5. 7-dimension trend

| Dimension | Previous | Now | Trend | Note |
|---|---|---|---|---|
| Completeness | — | 80 | — | 3 DoDs need GitHub / cluster |
| Traceability | — | 95 | — | |
| Security | — | 85 | — | scans not yet run |
| Performance | — | 75 | — | no load test yet |
| Readability | — | 90 | — | |
| Standards | — | 95 | — | ADR-008 added |
| Test coverage | — | 90 | — | PostgreSQL + E2E in CI only |

## 6. DoD

- [x] Keep / Problem / Try — at least one each
- [x] Action items have an owner and a due date
- [x] Actions that change standards are linked (RA-1-01 → DEV-PLAN, RA-1-04 → ADR-008)
