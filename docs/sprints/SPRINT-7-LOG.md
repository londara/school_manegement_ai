# Sprint 7 Log — Transfers, History, Reports and Operations

> **Sprint**: 7 (weeks 17–18) · **Plan**: [sprint-7-tasks.md](../design/sprint-7-tasks.md) (AGREED by PM 2026-12-10)
> **Tracking**: flow project *Daily Work* (1037205) — Sprint 7 Parts A–D
> **Status**: In progress — Part A started 2026-12-10. S7-T01 waits for the PM's backend restart on `sms_load`.

---

## PM decisions at the start (2026-12-10)

| Item | Decision |
|---|---|
| Sprint 7 start | "start Sprint 7" — task list agreed |
| Notification retention | 1 year (ADR-010 #13 corrected from 90 days) |
| Transfer view before accepting | Summary only: name, code, gender, date of birth, grade, sending school, yearly history summary |
| School dashboard | Today's attendance figures live (cached about 1 minute); the rest from the nightly refresh with `dataAsOf` |
| S7-T01 | The PM restarts the backend on current code against `sms_load` and says when it is up |

## Part A — Carry-overs and data model

| Task | Status | Evidence |
|---|---|---|
| S7-T01 Full-scale Telegram load run | ⏳ Waiting for the PM (backend restart) | — |
| S7-T02 Flyway V78 | 🔄 In progress | — |
| S7-T03 Sprint 6 follow-ups + temp password expiry | ⏳ Not started | — |
