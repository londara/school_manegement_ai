# ADR-007: Background Jobs, Retries and Idempotency

> **Status**: ACCEPTED (G2 approved 2026-12-03) · **Amended 2026-12-03 (PM)**: jobs are delivered by a **PostgreSQL queue** (`jobs` table, workers take work with `FOR UPDATE SKIP LOCKED`) instead of Redis Streams — same code on the developer PC (Redis 3.0, no Streams) and the servers; Redis stays for cache, locks, rate limits and idempotency
> **Date**: 2026-12-03
> **Author**: architect (Claude)
> **Approver**: [PM name], PM
> **Related ADR**: ADR-003, ADR-006

---

## 1. Context

- Ranking, PDFs, imports, exports, promotion and Telegram sending are too slow for a request (FR-OPS-002, NFR-PERF-05). Teachers on weak mobile internet retry saves (FR-ATT-001, FR-SCO-001). Telegram allows ~30 messages/s per bot.
- **Related requirements:** FR-OPS-002, FR-ATT-007, FR-PAR-005, NFR-PERF-05, NFR-AVAIL-04, API §7–8
- **Related threats:** TM-016, TM-017

## 2. Decision

> **Jobs are stored in PostgreSQL (`jobs` table + transactional outbox) and delivered to worker pods through Redis Streams; every state-changing POST / PUT accepts an `Idempotency-Key`; retries use exponential back-off with a dead-letter list.**

### Main choices

1. **Outbox:** the business transaction writes a `jobs` / `outbox` row; a relay publishes it to a Redis Stream after commit. If Redis is down, the relay retries — nothing is lost.
2. **Workers:** same Spring Boot code base, `worker` profile, separate Deployment; consumer groups per job type (`ranking`, `pdf`, `import`, `export`, `promotion`, `telegram`, `retention`, `summaries`).
3. **Locks:** Redis lock per school for ranking (`CALCULATION_IN_PROGRESS`), with a PostgreSQL advisory-lock fallback.
4. **Retries:** 3–5 attempts with exponential back-off + jitter; then status `FAILED` and a dead-letter entry with an ops alert.
5. **Idempotency:** `Idempotency-Key` stored in Redis for 1 h (amended 2026-12-14 from 24 h, review N-09: the app retries within seconds, and stored answers can carry phone numbers and emails) with request hash and response; same key + same body → same response; same key + different body → 422; key in progress → `REQUEST_IN_PROGRESS`. Database unique constraints are the final guard (e.g. one attendance per class per day).
6. **Telegram:** priority queues (absence alerts > results ready > announcements); global rate limiter per bot; failed messages kept in `notifications` with status.
7. **Scheduling:** nightly jobs (summaries, retention, audit chain check) via a scheduler with a Redis / DB lock so only one pod runs each job.

## 3. Considered Alternatives

| # | Option | Chosen |
|---|---|---|
| A | **PostgreSQL outbox + Redis Streams** | **Yes** — no new system; Redis already required |
| B | RabbitMQ | No for pilot — another HA system to run in the DC |
| C | Kafka | No — too heavy for the need |

## 4. Consequences

- **Positive:** no lost jobs on crashes; safe retries from weak connections.
- **Negative:** Redis Streams has fewer built-in tools than RabbitMQ → a small job dashboard is built (job list + retry) for operators.

## 5. Verification

| Item | How | When | Threshold |
|---|---|---|---|
| Duplicate saves | TC-004-02 (same key twice) | Every PR | Saved once |
| Lost jobs | Kill worker during job (chaos test) | Sprint 7 | Job finishes after restart |
| Telegram rate | Load test with mock Bot API | Sprint 6 | ≤ 30 msg/s per bot, no 429 storms |

---

**Approval**

| Date | Approver | Comment | Status |
|---|---|---|---|
| 2026-12-03 | PM | G2 approved | APPROVED |
| 2026-12-03 | PM | Amendment A1 approved (PostgreSQL queue) | APPROVED |

## Amendment A1 — PostgreSQL queue instead of Redis Streams (2026-12-03, Sprint 2)

**Why:** the developer PC runs Windows Redis 3.0 (no Streams, RISK-021), and two delivery paths (Streams on servers, something else locally) would mean code that is only tested in one place.

**Decision (replaces choices #1–#2 above):**

1. The `jobs` table **is** the queue (V65). A job is inserted in the same transaction as the data that caused it, so it exists only if that data commits (the outbox and the relay are no longer needed).
2. Workers (`worker` process, `JobWorker`) claim waiting jobs with `SELECT … FOR UPDATE SKIP LOCKED` and mark them `RUNNING`; two workers never get the same job and never wait for each other. A partial index on waiting jobs keeps polling cheap however many finished jobs exist.
3. Retries: exponential back-off from 30 s up to 30 min, 3 attempts by default; business failures (`JobFailure`, e.g. `IMPORT_ROW_ERRORS`) end the job at once with their catalog code and file.
4. A heartbeat (updated with progress) finds jobs whose worker died; after 5 minutes they go back to the queue or fail when no attempts are left.
5. Redis keeps the other jobs it already had: cache, rate limits, locks and idempotency keys.

**Trade-off:** polling adds a small constant load on PostgreSQL (one indexed query per worker per second when idle); acceptable for the pilot and for national scale with a handful of worker pods. If job volume ever needs more, the `JobRepository` is the only class to change.

**Verified by:** `JobQueueIntegrationTest` (run, progress, retry, give up, stuck job, 4 parallel workers × 40 jobs without double claims).

### Implementation notes (Sprint 2 Part D, after code review)

No decision changed; these make A1 safe in practice:

- **Idempotent writes:** a handler that writes data records its result inside its own write transaction (`JobContext.recordResult`). On a retry it first checks `recordedResult()` and returns it instead of writing again, so a failure *after* commit (marking the job done, a cache error) never duplicates children's records.
- **Owner-checked outcomes:** `succeed`, `fail` and `retryLater` only update a job still locked by the worker that ran it; a worker declared stuck cannot overwrite a newer attempt.
- **Row-level security in handlers:** the worker sets system scope, which PostgreSQL only receives when a transaction starts. Handler reads therefore run inside a (read-only) transaction; never with plain auto-commit JDBC.
- **One process on a developer PC / CI:** the `local` profile sets `app.jobs.enabled=true` so the API process also runs jobs. Servers keep separate worker pods.
