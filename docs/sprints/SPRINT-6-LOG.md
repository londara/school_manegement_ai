# Sprint 6 Log — Telegram, Notifications and Announcements

> **Sprint**: 6 (weeks 15–16) · **Plan**: [sprint-6-tasks.md](../design/sprint-6-tasks.md) (AGREED by PM 2026-12-09)
> **Tracking**: flow project *Daily Work* (1037205) — Sprint 6 Parts A–D
> **Status**: Part A ✅ (verified locally, **not committed yet**: waiting for the PM); Parts B–D to do

---

## PM decisions at the start (2026-12-09)

| Item | Decision |
|---|---|
| Sprint 6 start | "start sprint 6" — task list agreed |
| Absence alert timing | 30 minutes after the save; a correction in that time counts; one alert per child, guardian and day |
| Telegram link code | Both: the school admin (with a parent's temporary password) and the user in the profile |
| Bots | One system bot for the pilot, shardable later; development / CI / load use a mock Bot API |

## Part A — Data model, Telegram adapter, Sprint 5 follow-ups (2026-12-09)

| Task | Status | Evidence |
|---|---|---|
| S6-T01 Data model | ✅ Done | `V76__communication` (H2 copy: tables only): <ul><li>`notifications` (outbox): channel TELEGRAM / IN_APP, bot, priority 0–3, kind, status PENDING / SENT / FAILED / CANCELLED, attempts, `send_after`, `last_error`, related record, **unique `dedupe_key`**, read at; partial indexes for the sender (`PENDING` only), the bell and unread count, pending per user, retention</li><li>`announcements`: one target (class / school / district / province / country), audience, Telegram yes / no, edited / removed, version; indexes per target</li><li>`users.telegram_linked_at`, `telegram_bot`, `announcements_read_at`; link-code lookup index on `verification_codes`; setting `absence_alert_delay_minutes` = 30</li><li>**RLS**: messages — a user reads and marks read only their own; **only system sessions write** them. Announcements — written only inside the target's scope (school staff, district / province officers, nationwide roles), never by families; read by the school's staff and families, area announcements by anyone</li></ul>New `PostgresMigrationTest.notificationsAndAnnouncementsFollowTheirRules` (runs in CI) |
| S6-T02 Follow-ups + synthetic data | ✅ Done | <ul><li>**RA-5-04**: backend README checklist #12 (every "check, then write" names its lock or is a conditional write) and #13 (messages only through a job)</li><li>Synthetic `--telegram` (needs `--parents`): every second parent linked to a fake chat (`8000000…`), one parents' announcement per school by its director; safe to re-run. New testdata test (27 pass). CI loads it and checks `telegram=ok`, `announcements=10`</li></ul> |
| S6-T03 Telegram adapter + ADR-010 | ✅ Done (ADR-010 **PROPOSED**) | [ADR-010](../design/adr/ADR-010-telegram-messaging.md). `kh.sms.communication`: <ul><li>`TelegramProperties` (`app.telegram.*`; tokens and secrets only from the environment; `toString` never prints them)</li><li>`HttpTelegramClient` (JDK HTTP client; 200 / 429 `retry_after` / 403 and "chat not found" / 5xx / other 4xx; the token is in the URL, so neither the URL nor exception texts are kept)</li><li>`TelegramRateLimiter` (Redis counter per bot and second, default 25 / s over all pods; 1 s per chat)</li><li>`NotificationRepository` (queue with dedupe, in-app, claim by priority with `SKIP LOCKED` and a 2-minute lease, sent / retry / finish, unlink a blocked chat)</li><li>`TelegramSender` (worker; virtual threads, 16 in flight; 429 pauses the bot without counting the try; 403 unlinks and cancels; back-off 15 s … 30 min, FAILED after 6; reset codes cleared once sent; metrics `sms.telegram.messages{bot,outcome}`)</li><li>`MockTelegramApi` (`/mock-telegram/**`, only with `app.telegram.mock.enabled` — local profile and tests)</li></ul>Tests: `TelegramSenderIntegrationTest` (7), `TelegramRateLimiterTest` (3), `HttpTelegramClientTest` (4, real HTTP to the mock) |

### Found while building Part A

| Finding | Fix |
|---|---|
| `PostgresApiIntegrationTest` **failed instead of being skipped** on a PC without the PostgreSQL test database: its "only when `SMS_TEST_PG_URL` is set" condition was on the abstract base class, and JUnit does not inherit it. CI always sets the variable, so it never showed there | The condition is repeated on the test class; the PC build now skips it as intended |
| Per-chat gap: two messages to the same parent in one batch — the second waits 1 s (as designed); the first test version expected both at once | Test fixed to expect the wait |
| One multi-line shell edit (`SecurityConfig`) instead of the Edit tool (RA-2-04) | Diff checked, correct; Edit tool used afterwards |

### Part A results

| Check | Result |
|---|---|
| Backend `mvnw verify` (H2; PostgreSQL and real-Redis tests skipped on this PC, run in CI) | **267 tests, 0 failures, 24 skipped**; coverage gates met |
| Testdata `node --test` | 27 pass |
| Migration rules (`check-migrations.sh`) | pass |
