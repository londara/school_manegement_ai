# ADR-010: Telegram Messaging — Outbox Table, Priority Sender, One Shardable Bot

> **Status**: PROPOSED (decisions in §2 #1–#3 by the PM, 2026-12-09; the rest waits for the Sprint 6 gate)
> **Date**: 2026-12-09
> **Author**: architect + adapter-builder (Claude)
> **Approver**: [PM name], PM
> **Related ADR**: ADR-006 #8–10 (webhook, linking, outgoing), ADR-007 #1 / #6 (outbox, Telegram priority), ADR-003 (Redis is never the source of truth)

---

## 1. Context

- Parents get Telegram messages: absence alerts the same day (FR-ATT-007), "results ready" (FR-PAR-005), announcements (FR-COM-001), password reset codes (FR-AUTH-006), and bot answers (`/attendance`, `/results`, link codes; FR-PAR-001/004). No SMS (BR-058).
- Telegram allows about **30 messages per second per bot** and about 1 per second per chat; over that it answers `429` with `retry_after`. A chat that blocked the bot answers `403`.
- Telegram may be slow or down; login, attendance and scores must keep working (NFR-AVAIL-04, TM-017).
- Scale: up to ~1M parents. One bot sends 1M messages in about **9 hours**; the pilot (1–3 schools, a few thousand parents) needs minutes.
- **Related requirements:** FR-ATT-007, FR-PAR-001/004/005, FR-COM-001..003, FR-AUTH-006, NFR-AVAIL-04, NFR-SEC-CHANNEL, NFR-USE-05

## 2. Decision

> **Every message is a row in the `notifications` table (outbox). User actions only queue a job; the job writes the messages with system rights; a sender in the worker sends them in priority order through one shared rate limit per bot. One system bot for the pilot; the bot number is stored per user so schools can later be split over several bots.**

| # | Topic | Decision |
|---|---|---|
| 1 | Absence alert timing | **30 minutes after the save** (`absence_alert_delay_minutes`). Saving the sheet queues a job with `run_after = save + 30 min`; the job reads the sheet **as it is then**, so a correction in those 30 minutes is simply what gets sent. One alert per child, guardian and day (`dedupe_key`). Corrections after the alert send nothing more (PM 2026-12-09) |
| 2 | Link code | **8 digits** (10^8; was 6 until the Sprint 6 security review F1), 10 min, single use, stored as a hash. Made by **the user in their profile or by the school admin** for a parent login (PM 2026-12-09). Wrong codes count **per chat (5 / 15 min) and per bot (300 / h)**, so new chats cannot spread the guessing. A link to a new chat **moves** the link: the old chat is told at once and the change is audited (`REPLACED`). A staff code for a parent who is already linked needs `replace=true` (409 `TELEGRAM_ALREADY_LINKED` otherwise; review F4) |
| 3 | Bots | **One bot for the pilot**, shardable: `users.telegram_bot` and `notifications.bot`; a chat is only written to by the bot it linked through (PM 2026-12-09) |
| 4 | Outbox | `notifications` rows: channel `TELEGRAM` / `IN_APP`, priority, status `PENDING` / `SENT` / `FAILED` / `CANCELLED`, attempts, `send_after`, `last_error`, unique `dedupe_key`. Removing an announcement or withdrawing results **cancels** their still-`PENDING` rows (`related_type`, `related_id`; partial index V77), after the commit and in a new system transaction (code review M2) |
| 5 | Who writes messages | Only **system sessions** (jobs, webhook processing, the sender) — row-level security. A teacher's save never writes a parent's message directly; it queues a job in the same transaction (ADR-007 #1) |
| 6 | Priority | 0 interactive (bot replies, reset codes) · 1 absence · 2 results ready · 3 announcement. The sender claims by `(priority, send_after, id)` with `FOR UPDATE SKIP LOCKED` |
| 7 | Rate limits | Per bot: a counter per wall-clock second in Redis, default **25 / s** (margin under 30), shared by all worker pods. Per chat: `SET NX` for 1 s. Redis down → per-process fallback (a few 429s at worst, handled by #8) |
| 8 | Telegram answers | `200` → SENT · `429` → the bot pauses for `retry_after`, the message waits, the try is **not** counted · `403` / "chat not found" → the user is **unlinked** and their waiting messages cancelled · `5xx`, timeout, network → back-off 15 s, 30 s, 1 min … ≤ 30 min, FAILED after 6 tries · other `4xx` → FAILED |
| 9 | Delivery guarantee | **At least once.** A claim moves `send_after` forward by a 2-minute lease; a sender that dies mid-send leaves the message to be retried. A crash between Telegram's `200` and the SENT update can send one message twice (rare; acceptable for these texts) |
| 10 | Secrets | Bot token and webhook secret only from the secret store (`APP_TELEGRAM_BOTS_0_TOKEN`, `…_WEBHOOK_SECRET`); never logged (the token is in the URL: only the status and Telegram's description are kept). Reset codes are cleared from `message` once sent or given up. Logs carry message IDs and outcomes, never texts or chats |
| 11 | In-app | Results ready (and later absences) also as `IN_APP` rows for the bell. Announcements are **not** copied per reader: the bell counts announcements newer than `users.announcements_read_at` (a province announcement would otherwise be hundreds of thousands of rows); opening the announcement list sets it (`POST /me/notifications/read {"announcements":true}`, code review M3) |
| 12 | Test double | A **mock Bot API** (`/mock-telegram/**`, `app.telegram.mock.enabled`, local / CI only) answers like Telegram, keeps the messages for E2E tests, can answer 429 and 403. Unit and integration tests use a recording client |
| 13 | Table size | Not partitioned. The sender reads only `PENDING` rows through a tiny partial index; the bell reads one user's rows by `(user_id, id desc)`. At national scale ~20–40M rows a year; the retention job (Sprint 7) deletes rows older than **1 year** (PM 2026-12-10, matching the data lifecycle; was 90 days). Partitioning (as `audit_logs`) would break the unique `dedupe_key` and is not needed at that size |

## 3. Considered Alternatives

| # | Option | Chosen | Why not |
|---|---|---|---|
| A | Send inside the user's request | ✗ | A slow or down Telegram would slow or fail attendance saves (NFR-AVAIL-04) |
| B | Redis Streams queue | ✗ | Local Redis 3.0 has no Streams (ADR-007 A1); Redis is not the source of truth — a lost stream entry is a lost alert |
| C | **Outbox table + priority sender** | ✓ | Same transaction as the business change, survives restarts, priority and retries in SQL, works on H2 for tests |
| D | Send the absence alert at once, "sorry, present" on correction | ✗ | PM chose the 30-minute delay: fewer wrong alerts, one message |
| E | One bot per school | ✗ | 10,000 bots to create and secure; the shardable single bot covers the pilot and splits later |
| F | A Telegram library (e.g. TelegramBots) | ✗ | Two Bot API methods are needed (`sendMessage`, `setWebhook`); the JDK HTTP client keeps the dependency list and the token handling under our control |

## 4. Consequences

### Positive
- Telegram outages never block school work; messages wait and go out later in the right order.
- One place controls the rate for all pods; Telegram's own `429` is handled without message loss.
- Tests run without Telegram: recording client (integration), mock Bot API (HTTP, E2E, load).

### Negative / risks
- 1M "results ready" messages take ~9 h on one bot → before national roll-out add bots (#3) or send results messages in waves; tracked as RISK-007.
- At-least-once: a rare duplicate message after a crash (#9).
- Unlinked by a `403`: a parent who unblocks the bot must link again (they get a link code from the profile or the school).

## 5. Verification

| What | How | When | Pass |
|---|---|---|---|
| Priority, delay, 429, back-off, blocked, dedupe, code cleared | `TelegramSenderIntegrationTest` | S6-T03 | All pass ✓ |
| Rate limit per bot and per chat | `TelegramRateLimiterTest` | S6-T03 | ≤ budget per second ✓ |
| Real HTTP to the Bot API shape; token never in errors | `HttpTelegramClientTest` (mock Bot API) | S6-T03 | ✓ |
| Messages: only own rows, only system writes | `PostgresMigrationTest` (RLS) | CI | Pass |
| Fan-out speed, no loss, 429 bursts | k6 + mock Bot API (S6-T11) | Sprint 6 | ≤ 30 / s per bot, no lost / doubled messages |
| Telegram down | Integration (S6-T06): save attendance with the sender failing | Sprint 6 | Save works; alerts sent later |
