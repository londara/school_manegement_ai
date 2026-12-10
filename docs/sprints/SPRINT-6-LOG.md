# Sprint 6 Log — Telegram, Notifications and Announcements

> **Sprint**: 6 (weeks 15–16) · **Plan**: [sprint-6-tasks.md](../design/sprint-6-tasks.md) (AGREED by PM 2026-12-09)
> **Tracking**: flow project *Daily Work* (1037205) — Sprint 6 Parts A–D
> **Status**: **PM gate passed 2026-12-10** (self-evaluation 89.75 accepted; the full-scale T11 run is the first Sprint 7 task, RA-6-08). Parts A–C ✅, Part D ✅ except **S6-T12 (blocked, waiting for the PM)**; CI green on `8ef87b8` (run 48445109949). Retro: [SPRINT-6-RETRO.md](SPRINT-6-RETRO.md)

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
| Part A CI (commit 7b1994c) | all 6 jobs green (backend incl. PostgreSQL RLS tests, migrations, testdata, frontend, e2e, helm) |

## Part B — Telegram link, password reset, alerts, results ready, announcements (2026-12-09)

| Task | Status | Evidence |
|---|---|---|
| S6-T04 Link Telegram + webhook | ✅ Done | `TelegramLinkService`: 6-digit code (SHA-256 only, 10 min, single use, a new code replaces the old one; 10 codes / hour per user); the bot finds a code by its hash, wrong tries limited per chat (5 / 15 min); one chat per user and one user per chat; unlink (API-COM-07). Code from the profile (API-COM-06) **and** from the school for a parent login (`POST /guardians/{id}/telegram-link-code`, guardian must be visible; 404 without a login). Webhook (API-COM-08): secret header compared in constant time, private text messages only, replays dropped by `update_id` (24 h), work queued as a `TELEGRAM_UPDATE` job; Khmer digits accepted; answers in Khmer unless the user chose English. All audited. `TelegramLinkIntegrationTest` (7) |
| S6-T05 Password reset by Telegram | ✅ Done | API-AUTH-06/07 (public, CSRF): the request **only queues a job** — the same path, answer and time for every username (known, unknown, without Telegram); the job makes the code only for an active account with Telegram and queues it at priority 0; the job result is the same either way. Confirm: code + new password (password rules), 5 wrong tries (conditional counter), 10 min, single use (conditional write), then **every session ends** and the account is unlocked; Argon2 outside any transaction. Rate limits: 3 requests / 15 min per username, 10 per address; at most 3 codes / hour reach one account. Audited (`PASSWORD_RESET_CODE`, `PASSWORD_RESET`). `PasswordResetIntegrationTest` (7) |
| S6-T06 Absence alerts | ✅ Done | Saving today's sheet with an absence inserts one `ABSENCE_ALERT` job with `run_after` = save + `absence_alert_delay_minutes` (30). The job reads the sheet **as it is then** (a correction counts), sends to each absent child's guardians with Telegram in their language (Khmer digits), one per child, guardian and day (dedupe key); a later save sends nothing twice; old dates and a job that runs after midnight send nothing. Saving never touches Telegram. `AbsenceAlertIntegrationTest` (5) |
| S6-T07 Results ready + bot questions | ✅ Done | Publishing queues `RESULTS_READY`: in-app for every guardian with a login (and upper-secondary students), Telegram with the report book link for those linked; a republish says **"corrected"**; a stale or withdrawn publication sends nothing. Bot `/attendance` and `/results`: the chat must be linked; the data is read **as the linked parent** (`RunAs`: their permission checks and RLS, the cached family summary) so another family's child or an unpublished result can never be answered; one answer per child; teachers get "for parents". Tests in `ResultApiIntegrationTest` (2 new) |
| S6-T08 Announcements + in-app notifications | ✅ Done | API-COM-01..05. Target class / school / district / province / country, audience ALL / STAFF / PARENTS / STUDENTS. Write only inside the scope (school or class outside → 404 as everywhere; district, province or country outside → 403); author or in-scope manager edits (version check) and removes; audited. "For me": staff by their schools / district / province, parents by their children's schools and classes, students by their own. "Also on Telegram" → one set-based fan-out job at priority 3. Bell: list (keyset), unread counts (notifications + announcements since last look, capped at 99), mark read by IDs (only own) or all. Parent summary shows the 3 latest. `AnnouncementIntegrationTest` (5) |

### Found while building Part B

| Finding | Fix |
|---|---|
| The results-ready job first queried `student_results.student_id`; that table is keyed by enrollment | Joined through `enrollments`; caught by the new test |
| Tests sharing one database: messages left `PENDING` by earlier tests used up the bot's 25 / s and reached the fake Telegram, so counts were off in the full run only | Telegram tests start by cancelling pending messages and count only their own chat |
| A missing `boolean` field in a JSON body is rejected by Jackson 3 (400) | Optional flags are `Boolean` in request records |
| A text block after `" and"` lost its leading space (`nulland`) | Space added; covered by the test of the managed list |
| API group numbers collided (Telegram used 14 like Attendance) | Telegram 18, Announcements 19, Notifications 20 |

### Decisions taken while building (for PM review)

| Topic | Decision | Why |
|---|---|---|
| Absence alert statuses | Both absent with and without permission alert; late does not | "Parents of absent students" (FR-ATT-007); the text names the kind |
| Absence alert after midnight | A job that runs on a later day sends nothing | "The same day" (BR-027); avoids a stale alert after an outage |
| Bot reads as the parent | `RunAs` turns system scope off and uses the parent's own roles | The strongest guard against answering another family; reuses the API's checks |
| Announcement outside scope | School / class → 404 (project rule: no hint it exists); area → 403 | Consistent with every other endpoint |
| Two tests depended on machine speed: with a 1 ms per-chat gap, whether a second message to the same chat waits a round is a race (`TelegramSenderIntegrationTest` ordering, reset rate-limit count) | The tests check the order and run the sender a few rounds instead of assuming the timing |

### Part B results

| Check | Result |
|---|---|
| Backend `mvnw verify` (H2; PostgreSQL and real-Redis tests skipped on this PC, run in CI) | **293 tests, 0 failures, 24 skipped**; coverage gates met |
| Part B CI (commit 8197995) | all 6 jobs green (backend incl. PostgreSQL RLS tests, migrations, testdata, frontend, e2e, helm) |

## Part C — Staff and family screens (2026-12-09)

| Task | Status | Evidence |
|---|---|---|
| S6-T09 Staff screens | ✅ Done | `/announcements` (menu "main", everyone): "For me" list, and for `ANNOUNCEMENT_MANAGE` an "I manage" tab with edit (who / title / message, with the version; place and Telegram stay as posted, an edit is not resent) and remove (asks first). Write dialog: where (own school; district / province / country only for office roles), class or whole school, who should read it, title, message, "Also send on Telegram". Older items load by id (`before`). Guardians panel: "Create parent login" (temporary password shown once) and "Telegram code" slip (code, valid-until time, the bot, two steps, open the bot, print). Bell in the top bar: unread count (notifications + new announcements, 99+), latest 10, mark one / all read, every 5 min and on focus. Tests: `announcements/page.test.tsx` (6), `guardians-telegram.test.tsx` (5), `notification-bell.test.tsx` (5) |
| S6-T10 Everyone and families | ✅ Done | Profile: Telegram card (status, "Link Telegram" → code + "Open the bot" with the code filled in, checks every 5 s while the code is shown, "I have sent it", new code, unlink with confirm). Login: "Forgot password? Get a code on Telegram" → public `/forgot-password` (username → code typed in Western or Khmer digits + new password twice; a wrong code shows above the form; "Send a new code"). Child home: "School news" (the 3 latest, link to all) and a school-year switch for the report books (RA-5-05; years not started are not offered). Phone-first; Khmer digits for dates, times, counts and years. Tests: `telegram-link-card.test.tsx` (4), `forgot-password/page.test.tsx` (5), `family-news.test.tsx` (4) |

### Changed with Part C

| Change | Why |
|---|---|
| Menu: "Announcements" moved from the "coming soon" office group to the main group for everyone | It is a real screen now; menu, home and coming-soon tests now use Reports (Sprint 7) as the "later sprint" example |
| Login text "Ask your school admin for a new one" replaced by the link to the reset page | The reset page itself says to ask the school admin when no Telegram is linked |
| The link code on the slip stays in Western digits; the time is in Khmer digits on Khmer screens | The code is what the parent types to the bot (the bot accepts both) |

### Part C results

| Check | Result |
|---|---|
| Frontend `vitest run` | **91 files, 428 tests, 0 failures** |
| `tsc --noEmit`, `eslint` | clean |

## Part D — Load, check against official documents, QA (2026-12-09)

| Task | Status | Evidence |
|---|---|---|
| S6-T11 Telegram load test | ✅ Done (CI smoke green: 108 / 108, peak 25 / s, gap per chat ≥ 3.1 s, webhook p95 4.8 ms) — full local run waits for the PM | `src/infra/load/telegram-fanout.js`: a PARENTS announcement with Telegram per school (and with `RESULTS=1` a "results ready" round), plus a webhook burst with repeated updates. It checks: no message lost or doubled; the peak per second ≤ the per-bot limit; the shortest gap per chat ≥ 900 ms; webhook p95 < 1 s. CI smoke: 10 schools × 30 students, 10 updates/s for 20 s. The full run (sms_load, `--telegram`) needs a backend on Sprint 6 code; see "Waiting for the PM" |
| S6-T12 Check against the official score sheet and report book | ⏸ Blocked | Waits for the PM to send the documents |
| S6-T13 Sprint QA | ✅ Done | E2E 12 (link → absence alert → results ready → report book in Khmer), E2E 13 (reset by Telegram), E2E 14 (class announcement reaches only that class, in the app and on Telegram) in `e2e/telegram.spec.ts`; code review and security review findings fixed (below) |

### Found by the new E2E (CI run 48272679240)

| Problem | Fix |
|---|---|
| **"Results ready" and announcement Telegram jobs failed on PostgreSQL** with "conversion to class java.lang.Long from int4 not supported". They read `assessment_period_id`, `semester_id`, `district_id` (integer) and `province_id` (smallint) with `getObject(i, Long.class)`. H2 converts these silently, so every H2 test passed | Cast to `bigint` in the SQL (`ResultsReadyJob`, `AnnouncementFanoutJob`, `AnnouncementService.row`). The same bug was in `UserAdminService` when removing a district or province role (since Sprint 2), and is fixed there too. New PostgreSQL regression checks in `PostgresApiIntegrationTest`: every RESULTS_READY job succeeds, and a district announcement with Telegram fans out and can be removed |

### Review fixes (code review: APPROVE WITH FIXES; security review: conditional approve, nothing ≥ CVSS 7.0)

| Finding | Fix | Test |
|---|---|---|
| F1 / M1 Link code guessing over many chats; a new link silently took over (CVSS 6.5) | 8-digit codes; wrong codes also counted per bot (300 / h: then no code is tried until the hour is over); linking a new chat moves the link, tells the old chat at once and is audited `REPLACED` | `manyChatsGuessingPauseLinkingForTheWholeBot`, `linkingAnotherChatMovesTheLinkAndWarnsTheOldChat` |
| F4 A staff code quietly replaced a parent's link; no limit (4.9) | Staff codes: 409 `TELEGRAM_ALREADY_LINKED` unless `replace=true`; 10 codes / hour per parent; the guardians panel asks "replace?" first | `theSchoolMustAskToReplaceAParentsTelegram`, `guardians-telegram.test.tsx` (2 new) |
| F2 Reset confirm told which accounts had a live code (5.3) | A used-up code answers `INVALID_CODE` like a wrong one | `fiveWrongTriesEndTheCode` |
| F3 No daily cap on reset codes (5.9) | At most 6 codes a day besides 3 an hour (≤ 30 guesses a day) | `noMoreThanSixCodesADay` |
| M2 A removed announcement or withdrawn results kept sending | After the commit, their `PENDING` Telegram rows are cancelled (new partial index, V77) | `removingAnAnnouncementStopsItsUnsentTelegramMessages`, `withdrawingResultsStopsTheirUnsentMessages` |
| M3 Opening announcements never cleared the bell | `POST /me/notifications/read {"announcements":true}` when the "for me" list opens | `readingAnnouncementsClearsOnlyTheirCount`, `announcements/page.test.tsx` (1 new) |
| M4 No index for `lower(username)` (reset request, also login) | `ix_users_username_lower` (V77) | migrations run in CI (PostgreSQL) |
| Minor 4 The sender used a bot slot before the per-chat check | **Not changed (accepted).** Checking the chat first was tried and reverted: the chat mark ran out while the sender waited for the bot budget, and the CI smoke saw two messages to one chat 0 ms apart. A turned-back message costing one bot slot is the lesser problem | CI load smoke (`telegram_min_chat_gap_ms`) |
| Minor 5 The webhook could lose an update when queuing failed | The "seen" key is removed again, so Telegram's resend is handled | — (needs a database failure) |
| Minor 10 Frontend: bell "mark one" had no error message; posting did not refresh the bell; the child home used the UTC date | `onError`; the bell is refreshed after posting; Cambodia date | existing tests |

**Accepted trade-off (for PM review):** the per-bot pause (F1) means 300 wrong codes in an hour stop linking for everyone on that bot until the hour is over. Without it, many Telegram accounts could guess together. The pause is logged as a WARN, so operations can see it.

### Deferred review minors (carry over to Sprint 7, or PM decision)

| # | Finding | Proposal |
|---|---|---|
| 1 | A national fan-out runs in one transaction | Sprint 7: split it into school batches (one job per province) before the first national announcement |
| 2 | National STAFF announcements skip area officers | PM: should district and province officers get national staff news? |
| 3 | The absence-alert window is per day, not per change | Keep (ADR-010 #1: one alert per child, guardian and day) unless the PM wants a "corrected" alert |
| 6 | The creator keeps edit rights after losing the scope | Sprint 7: check the scope again on edit |
| 7 | Announcement lists sort by id, not `created_at` | Same order today (ids grow with time); revisit only if imports back-date announcements |
| 8 | `forChild` mixes the parents' and the students' audiences | Sprint 7: split by the reader's role |
| 9 | Some bot texts are hard-coded; claim batching | Sprint 7 clean-up |

### Found while fixing

| Problem | Fix |
|---|---|
| `SchoolApiIntegrationTest.gazetteerImportIsAllOrNothing` failed once: a random test district got code 8801, the code that test imports | Random test district codes are now 1000–7999 (`TestAccounts.district`) |
| First CI runs of the Telegram smoke (48278252608, 48281095610): "2 lost" and "shortest gap 0 ms" | Not app faults. The 2 "lost" parents are in school 7, whose 6A the promotion E2E graduates before the smoke, so they rightly get no announcement: CI now leaves school 7 out (`SKIP_SCHOOLS`). The 0 ms gap was an empty measurement (every webhook update came from a new chat, so no chat got two messages, and k6 reports an empty trend as 0): the burst now writes from 50 chats, so each gets several answers and the gap is really measured. The smoke now names missing messages, doubles and the closest pair. Third run (48443718350): 108 of 108 delivered, shortest gap 3.1 s, but "126 doubled": the bot rightly answers each update from the 50 chats with the same help text; doubles now count announcements only |
| Untested: the webhook forgetting an update it could not queue (minor 5), and the sender's background loop (only CI E2E ran it) | `TelegramWebhookControllerTest`, `theBackgroundSenderClaimsAndSendsUntilStopped`; communication package 91.7 % lines / 71.5 % branches (was 87.4 / 68.6) |

### Part D results (review fixes)

| Check | Result |
|---|---|
| Backend `mvnw verify` (H2; PostgreSQL and real-Redis tests skipped on this PC, run in CI) | **301 tests, 0 failures, 25 skipped**; coverage gates met |
| Frontend `vitest run` | **91 files, 431 tests, 0 failures** |
| `tsc --noEmit`, `eslint` | clean |
