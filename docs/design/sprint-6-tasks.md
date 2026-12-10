# Sprint 6 Task List — Telegram, Notifications and Announcements

> **Sprint**: 6 (weeks 15–16) · **Plan**: [DEV-PLAN §4.2](DEV-PLAN.md) — E8
> **Goal**: a parent **links Telegram** with a 6-digit code and from then on gets an **absence alert** the same day and a **"results ready"** message when results are published; they can ask the bot `/attendance` and `/results`. Anyone with Telegram linked can **reset their password** by a Telegram code. Directors and officers **post announcements** to staff, parents or students of a school or class (optionally also on Telegram), and everyone sees **in-app notifications**. Nothing is ever sent by SMS.
> **Requirements**: FR-AUTH-006 · FR-ATT-007 · FR-PAR-001, FR-PAR-004, FR-PAR-005 · FR-COM-001..003 · BR-027, BR-058, BR-063 · API-AUTH-06/07, API-COM-01..08 · NFR-SEC-CHANNEL, NFR-AVAIL-04, NFR-USE-05, NFR-COMPAT-03 · UC-006 (Telegram part), UC-009 · TM-003, TM-017
> **Status**: **AGREED** (PM, 2026-12-09 — "start sprint 6"; the three decisions below)
> **PM decisions (2026-12-09)**:
> - **Absence alert timing**: queued **30 minutes after** the teacher saves the sheet. A correction in those 30 minutes cancels or updates the alert; one alert per child per day. Corrections after the alert was sent send nothing more.
> - **Who makes the link code**: **both** — the school admin can make one when creating or resetting a parent login (shown and printable next to the temporary password), and any logged-in user can make one in their profile (API-COM-06).
> - **Bots**: **one system bot for the pilot**, designed so several bots can each serve a group of schools before national scale (Telegram allows ~30 messages/s per bot). The PM creates the real bot with BotFather before the pilot; development, CI and load tests use a **mock Bot API**.
>
> **Carried over from Sprint 5**:
> - S5-T12 known answers from an official sheet + report book layout (waits for PM inputs, RA-5-08) → S6-T12.
> - RA-5-04 review checklist (lock or conditional write for every "check, then write") → S6-T02.
> - RA-5-05 year switch on the family screens → S6-T10.
> - RA-5-07 one cross-feature E2E following a family through a staff action → S6-T13.
> - RA-5-03 local Redis like the servers — PM tool choice, not blocking.
>
> **Not in Sprint 6**:
> - Deleting guardian contact data 1 year after the last child leaves (NFR-OPS-RET) and other retention jobs → Sprint 7.
> - Ops alerts to a Telegram ops group (NFR-OPS-MON) → with monitoring in the Quality phase.
> - Several bots in production (sharding) — designed and tested with two mock bots, switched on only when needed.

---

## 1. Tasks

### Part A — Data model, Telegram adapter, Sprint 5 follow-ups

| ID | Task | Owner (agent) | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S6-T01 | Flyway (from **V76**): <ul><li>**notifications** (DB §4.12): recipient, channel `TELEGRAM` / `IN_APP` (no SMS), **priority** (absence > results > announcement), status `PENDING` / `SENT` / `FAILED` / `CANCELLED`, attempts, next try at, error, related type / id, **dedupe key** (unique: one absence alert per child, guardian and day), `send_after` (the 30-minute delay), read at (in-app)</li><li>**announcements** (school / class / audience, title, body, Telegram yes / no, created by, edited / removed)</li><li>`users.telegram_linked_at`, bot number (for later sharding)</li><li>RLS: a family session sees only its own notifications</li></ul>H2 copy; tiny partial index for the sender (`status = 'PENDING'`); indexes named per query | data-model-designer → backend-developer | — | DB §4.12, BR-027/058/063 | Migrates on PostgreSQL 18; RLS test: a parent cannot read another user's notifications |
| S6-T02 | Sprint 5 follow-ups: (a) RA-5-04 review checklist item in the backend README; (b) synthetic data: some synthetic parents **linked** to mock Telegram chats, synthetic announcements | backend-developer + qa-engineer | S6-T01 (b) | RA-5-04, TEST-PLAN §8 | Checklist updated; generator tests; CI loads linked parents |
| S6-T03 | **Telegram adapter and ADR-010**: Bot API client (send message, set webhook) with timeouts; **mock Bot API** for dev / CI / load (records messages, can answer 429 with `retry_after`, 403 "bot blocked"); **sender** in the worker: picks `PENDING` rows by priority (`SKIP LOCKED`), one global token bucket per bot (Redis, ~30 / s) and ~1 / s per chat, retries with back-off and `retry_after`, 403 → unlink the chat, `FAILED` after the last try; message texts km / en with Khmer digits; bot token only from the secret store | architect + adapter-builder | S6-T01 | ADR-006 #8–10, ADR-007 #6, NFR-AVAIL-04, NFR-USE-05 | ADR-010 written; tests: priority order, rate never above the limit, 429 handled, Telegram down → login / attendance / scores still work |

### Part B — APIs

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S6-T04 | **Link Telegram**: API-COM-06 (logged-in user makes a code), school admin makes a code for a parent login (with the temporary password, PM 2026-12-09), API-COM-07 unlink; **webhook** API-COM-08: secret header checked in constant time, answers ≤ 1 s, work queued; `/start <code>` or the code as text links the chat (code: hash only, 10 min, 5 tries, single use; `INVALID_CODE`, `CODE_ATTEMPTS_EXCEEDED`, `TELEGRAM_ALREADY_LINKED`); replies in the user's language. Audited | backend-developer + security-auditor | S6-T03 | FR-PAR-001, ADR-006 #8/9, TM-003 | Tests: wrong secret → 401 and nothing done; expired / reused code refused; one chat per user; replayed update ignored |
| S6-T05 | **Password reset by Telegram** (API-AUTH-06/07): request always answers `202` with the same text and in about the same time (account exists or not, linked or not); code to the linked chat; confirm with code + new password (password rules, 5 tries, 10 min, single use); then all sessions of the user are logged out. Rate limited per username and per address. Audited | backend-developer + security-auditor | S6-T03, S6-T04 | FR-AUTH-006, BR-058 | Tests: unknown user and known user look the same; used / expired code refused; sessions revoked |
| S6-T06 | **Absence alerts** (FR-ATT-007): when a sheet is saved, an alert for each absent child's linked guardians is queued with `send_after = save + 30 min` (PM 2026-12-09); a correction before then cancels or updates it; one alert per child, guardian and day (dedupe key); text in the guardian's language with the date and class, Khmer digits | backend-developer | S6-T01, S6-T03 | FR-ATT-007, BR-027 | Tests: correction cancels; resave does not double; no alert for a guardian without Telegram; saving attendance works when Telegram is down |
| S6-T07 | **Results ready + bot questions**: on publish (API-RES-04) queue "results ready" with a link to the report book for each linked guardian (and upper-secondary student) of the class, plus an in-app notification; republishing says "corrected" (FR-PAR-005). Bot commands `/attendance` and `/results` (FR-PAR-004): only the linked user's own children, published results only, from the cached family data; several children → one answer per child | backend-developer | S6-T03, S6-T04 | FR-PAR-004/005, BR-039/051 | Tests: unpublished never answered; other family never answered; unlinked chat gets "link first" |
| S6-T08 | **Announcements + in-app notifications** (API-COM-01..05): create / edit / remove with scope checks (school staff: own school or class; officers: inside their district / province; BR-063, `FORBIDDEN` outside); audiences ALL / STAFF / PARENTS / STUDENTS; "also on Telegram" → a fan-out job queues messages at the lowest priority; list for me (newest first); my notifications, mark read (IDs or all); latest announcements in the parent summary (API-PAR-02) | backend-developer + security-auditor | S6-T01, S6-T03 | FR-COM-001..003, BR-063 | Tests: parents of 7A only see a 7A parents announcement (TC-009-01); outside scope → `FORBIDDEN`; announcement saved when Telegram is down |

### Part C — Screens

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S6-T09 | **Staff screens**: announcements (list, write with audience and school / class, "also on Telegram", edit, remove); "Telegram link code" for a parent login next to the temporary password (printable slip); notification bell and list | frontend-developer | S6-T04, S6-T08 | FR-COM-001/002, FR-PAR-001 | Component tests; Khmer / English |
| S6-T10 | **Everyone / family**: "Link Telegram" in the profile (code, button that opens the bot, linked state, unlink); "Forgot password? Get a code on Telegram" on the login page; notification bell; announcements on the parent home; **year switch** on the family screens (RA-5-05). Phone-first, Khmer digits | frontend-developer | S6-T04, S6-T05, S6-T08 | FR-PAR-001, FR-AUTH-006, FR-COM-002, RA-5-05 | Component tests; E2E on Android |

### Part D — Load, QA

| ID | Task | Owner | Depends on | Requirements | Done when |
|---|---|---|---|---|---|
| S6-T11 | **Load** (early): (1) Telegram fan-out with the mock Bot API — "results ready" for many classes and a morning of absence alerts: never above ~30 / s per bot, no lost and no doubled messages, 429 bursts survived; time for 1M messages per bot extrapolated; (2) webhook burst: p95 ≤ 1 s; plus a CI smoke | qa-engineer | S6-T03, S6-T06, S6-T07 | ADR-007 tests, TEST-PLAN §6 | Report in the sprint log; thresholds fail when no work is done |
| S6-T12 | **Known answers from a real sheet** and **report book layout** (S5-T12, carried over) | qa-engineer | PM inputs | EXT-001/002, FR-RES-001/004 | Test passes, or every difference is decided by the PM |
| S6-T13 | Sprint 6 QA: E2E 3 of the TEST-PLAN "parent links Telegram (mock), gets an absence alert, opens the report book in Khmer"; E2E "password reset by Telegram"; cross-feature E2E (RA-5-07) "director publishes → linked parent gets results ready → opens the report book; announcement to parents of 7A reaches only them"; coverage; independent review; security review of the webhook, link codes and reset; 7-dimension self-evaluation; retro | qa-engineer + code-reviewer + security-auditor | All | TEST-PLAN §3–4 | Coverage ≥ 80 / 70; review findings fixed; score ≥ 90 or escalation |

## 2. Task DAG

```mermaid
flowchart LR
  T01[T01 notifications, announcements, link fields] --> T03[T03 Telegram adapter + ADR-010]
  T01 --> T02b[T02b synthetic linked parents]
  T02a[T02a review checklist]
  T03 --> T04[T04 link Telegram + webhook]
  T04 --> T05[T05 password reset]
  T03 --> T06[T06 absence alerts]
  T04 --> T07[T07 results ready + bot questions]
  T03 --> T08[T08 announcements + in-app]
  T04 & T08 --> T09[T09 staff screens]
  T04 & T05 & T08 --> T10[T10 profile, login, family]
  T06 & T07 --> T11[T11 load]
  T12[T12 known answers, layout]
  T02a & T09 & T10 & T11 & T12 --> T13[T13 Sprint QA]
```

## 3. Design notes

- **Telegram is never in a user's request.** Saving attendance, publishing results and posting an announcement only write `notifications` rows in the same transaction; the worker sends them later. If Telegram is down, nothing the user does fails (NFR-AVAIL-04); messages wait and are retried.
- **Priority and rate in one place.** One sender per bot takes the oldest `PENDING` rows in priority order (absence > results > announcement) with `SKIP LOCKED`, through one Redis token bucket per bot, so several worker pods together never exceed the bot's limit.
- **The webhook trusts nothing it is not given.** Secret header (constant-time compare), Telegram IP allow-list at the ingress, update IDs remembered so a replay does nothing; codes stored only as hashes; the reply never says whether an account exists.
- **No personal data in Telegram beyond what the parent already sees.** Messages name the child (first name) and the class, never scores of other children, never passwords (temporary passwords are never sent on Telegram).
- **Delayed absence alert = fewer wrong alerts.** The 30-minute `send_after` and the dedupe key make a correction cancel the alert instead of sending a second message.
- **Scale.** 1M "results ready" messages through one bot take ~9 hours at 30 / s; the pilot needs minutes. The `bot` number on each user lets us split schools over several bots later without changing the sender.

## 4. Needed From the PM in Sprint 6

- [x] Agreement on this task list — 2026-12-09 ("start sprint 6").
- [x] Absence alert timing — 30 minutes after save (2026-12-09).
- [x] Link code — school admin and user both (2026-12-09).
- [x] Bots — one system bot for the pilot, shardable (2026-12-09).
- [ ] **A real Telegram bot** made with BotFather (name, picture, token into the secret store) — before the pilot; not needed for this sprint.
- [ ] Carried over: one official filled score sheet, EXT-001 curriculum values, EXT-002 mention bands, an official report book (RA-5-08).
- [ ] Open from Sprint 5: `--no-sandbox` for the PDF worker (ADR-009); one next-year class per class at promotion vs. per student.

## 5. Gate (2026-12-10)

- [x] **PM gate passed** with self-evaluation 89.75 (below 90, escalated and accepted).
- **Carried into Sprint 7, task 1**: the full-scale S6-T11 run (sms_load, `--telegram`, 100 schools) on a backend with Sprint 6 code (RA-6-08). Needs the PM to restart the backend or provide what the run needs.
- **Carried**: S6-T12 (official documents, RA-6-07).
- **Open PM decisions**: the per-bot pause after 300 wrong link codes an hour; national STAFF announcements for district / province officers.
