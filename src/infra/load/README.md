# Load tests (k6)

`attendance-morning.js` simulates the busiest hour of the system: teachers taking attendance between 7:00 and
8:00 (NFR-SCALE-02: 100,000 teachers). Each virtual user is one synthetic teacher on their own phone. It logs in
once, keeps its session, and then repeatedly opens the sheet of one of its classes and saves it with about 5 % of
the students late or absent, exactly as the phone screen does (GET sheet, then PUT with `version` and an
`Idempotency-Key`).

Requests arrive at a fixed rate (`constant-arrival-rate`). A slow server therefore shows up as higher latency and
dropped iterations, not as a slower test.

## Before you run it

1. Use a backend with **synthetic data** (`src/infra/testdata`), loaded for the current school year:

   ```bash
   SMS_SYNTH_PASSWORD=... node src/infra/testdata/generate.mjs --schools 100 --teachers 10 --students 300 \
     --classes-per-grade 2 --year 2026-2027 --attendance-weeks 3 --out synthetic.sql
   PGOPTIONS="-c sms.synthetic_ok=yes" psql -d <load database> -v ON_ERROR_STOP=1 -f synthetic.sql
   ```

2. **Never** run it against production or a database with real schools. It only uses `syn.*` accounts, but it
   writes attendance for today.
3. Install k6 v2.4.0 (<https://grafana.com/docs/k6/latest/set-up/install-k6/>).

## Run

```bash
k6 run -e BASE_URL=http://localhost:8080 -e SYNTH_PASSWORD=... \
       -e SCHOOLS=100 -e TEACHERS=10 -e VUS=1000 -e RATE=28 -e DURATION=2m \
       src/infra/load/attendance-morning.js
```

| Variable | Default | Meaning |
|---|---|---|
| `BASE_URL` | `http://localhost:8080` | Backend (or the web front door) |
| `SYNTH_PASSWORD` | — (required) | Password of the synthetic users (`SMS_SYNTH_PASSWORD` used by the generator) |
| `SCHOOLS`, `TEACHERS` | 10, 3 | Use the teachers `syn.s00001.t001` … of the first `SCHOOLS` schools |
| `VUS` | 50 | Virtual users = teachers in use (at most `SCHOOLS × TEACHERS`; never shared) |
| `RATE` | 5 | Sheet + save rounds per second |
| `DURATION` | `1m` | Test length |
| `SUMMARY_JSON` | — | Also write the full k6 result to this file |
| `EXPECT_SAVES` | 1 | `0` when no day can be edited (September–October); otherwise a run without any save fails |

Each virtual user sends `X-Forwarded-For: 10.x.y.z`, so it counts as its own client address for the login
limits (20 per address per minute). This only works when the backend trusts the header: locally and in CI it
trusts it from localhost.

## Pass / fail

| Threshold | Requirement |
|---|---|
| sheet `p(95) < 200 ms`, `p(99) < 500 ms` | NFR-PERF-02 |
| save `p(95) < 300 ms`, `p(99) < 800 ms` | NFR-PERF-03 |
| `http_req_failed{phase:work} < 0.1 %`, checks > 99.9 % | NFR-SCALE-01 |
| no failed login, at least one save | a run that did no work must not pass (the thresholds above have no samples then) |
| `http_reqs{name:sheet}` and `{name:save}` `count > 0` | every judged request has samples (RA-6-04, below) |

**Rules for every load script (RA-6-04, Sprint 6 retro).**
1. *No empty measurement passes.* k6 shows a Trend without samples as 0, so `p(95) < 200` would pass on a run that
   never made that request. Each judged request has a `http_reqs{name:…}: ["count>0"]` threshold next to its time
   limit; a custom Trend is judged only together with a counter that proves it has samples.
2. *Leave out data other tests change.* A smoke that runs after the E2E tests in CI skips what they change (e.g.
   `telegram-fanout.js` `SKIP_SCHOOLS=7`: the promotion E2E graduates that school's 6A), so a pass or fail is about
   the server, not about another test's leftovers.

Login *time* is not judged (logins are held back on purpose, see below), but it is shown in the output.

**Reading the result.** `skipped` counts rounds of teachers without a class (about 13 % in the synthetic data)
and days that cannot be edited (September–October, between school years; on Sundays the script takes Saturday). `failed logins` are
logins that were refused or busy; that teacher tries again in its next round. `dropped` means k6 had no free
virtual user, which happens when the server is too slow for the rate.

## What 100,000 teachers means

100,000 saves in one hour is about **28 saves/s on average** and about **85/s** at a 3× peak. Each save is one
sheet read plus one save. The first logins of the morning are the expensive part: each Argon2id password check
takes a full CPU core and about 19 MB of memory. The backend therefore runs at most *half the CPU cores* of them at
once (`app.security.password.max-concurrent`). Extra logins wait their turn, and a login that cannot start within
10 s gets "busy, try again" (`SERVICE_UNAVAILABLE`). This keeps attendance fast while everyone logs in.

## Results day (`results-day.js`, S5-T11)

Just after a school publishes a test's results, the parents open the app. Each virtual user is one synthetic
parent (`syn.s00001.p0001` …, data loaded with `--scores --parents`) on their own phone: it logs in once, then
each round opens the home screen as the app does — my children, one child's summary, the list of published
report books and the report book (API-PAR-01..04) — sending the last ETag (`If-None-Match`) like a browser.

`setup()` first makes the results exist, as the directors would, for schools 1..`SCHOOLS`: lock the first test,
calculate the school (job), publish every class. Running it again is harmless (locked / published stay so). With
`PDF_CLASSES` > 0 it then asks for that many class report book PDFs and prints how long they took (needs
Chromium on the backend, `APP_PDF_CHROMIUM_PATH`).

```bash
k6 run -e BASE_URL=http://localhost:8080 -e SYNTH_PASSWORD=... -e SCHOOLS=100 -e PARENTS=10 -e VUS=1000 \
       -e RATE=50 -e RAMP=60s -e DURATION=2m -e PDF_CLASSES=100 src/infra/load/results-day.js
```

| Variable | Default | Meaning |
|---|---|---|
| `SCHOOLS`, `PARENTS` | 10, 10 | Schools published in setup; parents `p0001…` per school used as virtual users |
| `VUS` | 100 | Virtual users = parents in use (at most `SCHOOLS × PARENTS`) |
| `RATE`, `DURATION`, `RAMP` | 10, `1m`, — | Home screens per second; `RAMP` first climbs from 1/s (parents join over time) |
| `PDF_CLASSES` | 0 | Class report book PDFs to time in setup |
| `JOB_WAIT_S` | 600 | Longest wait for one setup job |

| Threshold | Requirement |
|---|---|
| report book `p(95) < 50 ms`, `p(99) < 150 ms` | NFR-PERF-01 (published book: cached read) |
| children, summary, results `p(95) < 200 ms`, `p(99) < 500 ms` | NFR-PERF-02 |
| `http_req_failed{phase:work} < 0.1 %`, checks > 99.9 % | NFR-SCALE-01 |
| no failed login, at least one report book read; setup must publish at least one class | a run that did no work must not pass |

`304` answers (ETag unchanged) count as success and are shown; `no child / no book` counts parents whose child
has no published book (e.g. a class whose scores were incomplete).

## CI

The `e2e` job runs a 30-second smoke test after the E2E tests: 30 teachers (10 schools × 3) at 5 rounds per
second, with the same thresholds. It proves that the script and the API still fit together and catches large
regressions. The full-size numbers come from runs like the one above; results are recorded in
`docs/sprints/SPRINT-3-LOG.md`. The same job also runs `scores-month-end.js` (30 teachers) and, last,
`results-day.js` (30 parents of 10 schools at 5 home screens/s, no PDF timing) — results in the Sprint 4 and 5 logs.

---

# Month-end score entry (`scores-month-end.js`, S4-T09)

At the end of a month every teacher types the scores of the monthly test. Each virtual user is one synthetic
teacher: it logs in once, reads its classes, the year's tests (not locked) and each class's subjects, as the
screens do; then every round opens one score sheet (API-SCO-01) and saves the whole sheet with new scores, about
5 % absent (API-SCO-02, with `version` and an `Idempotency-Key`).

Load the synthetic data **with `--scores`** (the December test and the semester 1 exam), then:

```bash
k6 run -e BASE_URL=http://localhost:8080 -e SYNTH_PASSWORD=... \
       -e SCHOOLS=100 -e TEACHERS=10 -e VUS=1000 -e RATE=85 -e RAMP=60s -e DURATION=2m \
       src/infra/load/scores-month-end.js
```

The variables are the same as above, plus:

| Variable | Default | Meaning |
|---|---|---|
| `RAMP` | — | Climb from 1/s to `RATE` over this time first, so teachers join (and log in) over time as on a real day. Without it, every teacher logs in during the first seconds at the full rate: that measures the login burst (see `attendance-morning.js`), not score entry |

Thresholds are the same (NFR-PERF-02 sheet, NFR-PERF-03 save, NFR-SCALE-01 errors, no failed login, at least one
save). The class overview time is shown but not judged (it is opened once per class).

**What rate?** About 10,000 schools × 20 classes × 8 subjects ≈ 1.6 million sheets per monthly test. Entered over
5 working days of 8 hours that is about **11 sheets/s**, about **33/s** at a 3× peak. The runs use 28/s and 85/s
(as for attendance), which is more. Results are recorded in `docs/sprints/SPRINT-4-LOG.md`.

**CI** runs a 30-second smoke after the attendance one: 30 teachers at 5 sheets/s.

---

# Telegram fan-out and webhook burst (`telegram-fanout.js`, S6-T11)

Runs against the **mock Bot API** inside the backend (`/mock-telegram`, `local` profile only: never on a server
facing the internet). The mock records every message the bot sends with the time it arrived, so the script can
check what the sender did. Load the synthetic data **with `--parents --telegram`** (every second parent linked to
a fake chat).

**Fan-out.** `setup()` clears the mock's record, then each school's director posts one announcement to the
parents "also on Telegram" (lowest priority); with `RESULTS=1` the director also publishes the first test, which
queues results-ready messages (higher priority) at the same time. `teardown()` waits until every linked parent of
every school has the announcement (the synthetic data says exactly who: chat `800000000000 + school × 10000 +
guardian`, guardians 1, 3, 5 …) and then checks:

| Threshold | Requirement |
|---|---|
| at most `LIMIT` (30) messages in any calendar second | Telegram's limit per bot (ADR-010; the backend aims at 25 / s) |
| shortest gap between two messages to one chat ≥ 900 ms | ~1 message / s per chat (Telegram) |
| lost = 0, doubled = 0 | no announcement missing, none sent twice to one chat (the bot rightly answers each update, so its answers are not counted) |
| at least one announcement posted and delivered, no failed director login | a run that did no work must not pass |

It also prints the most messages in *any* 1-second window, the 429 answers the mock gave, the delivery rate and
how long 1,000,000 messages would take one bot at that rate.

**Webhook burst** (the measured load). Each iteration posts one update to the webhook like Telegram does, from a
chat the bot does not know (`900000000000 + n`, the bot answers "link first" once); one update in ten is a repeat
of the previous one (Telegram resends when it got no 200 in time) and must also get 200 without doing anything
again. Threshold: webhook p95 < 1 s, p99 < 2 s (API-COM-08), errors < 0.1 %.

Start the backend for a full run with a mock that sometimes answers 429, and keeps enough messages:

```bash
APP_TELEGRAM_MOCK_TOO_MANY_EVERY=500 APP_TELEGRAM_MOCK_KEEP=200000 <start the backend with profiles api,local>
k6 run -e BASE_URL=http://localhost:8080 -e SYNTH_PASSWORD=... -e SCHOOLS=100 -e STUDENTS=300 -e RESULTS=1 \
       -e RATE=100 -e DURATION=2m src/infra/load/telegram-fanout.js
```

| Variable | Default | Meaning |
|---|---|---|
| `SCHOOLS`, `FIRST_SCHOOL` | 10, 1 | Schools whose director posts (`syn.s00001.director` …) |
| `SKIP_SCHOOLS` | — | Comma list of school numbers to leave out (CI: `7`, whose 6A the promotion E2E graduates) |
| `STUDENTS` | 30 | The generator's `--students` (it tells which parents are linked) |
| `RESULTS` | — | `1`: also publish the first test of each school (results-ready messages) |
| `RATE`, `DURATION`, `VUS` | 20, `30s`, 20 | Webhook updates per second, how long, virtual users |
| `WEBHOOK_CHATS` | 50 | Chats the burst writes from: each sends several updates, so the ~1 s gap per chat is measured |
| `WEBHOOK_SECRET`, `BOT` | the local profile's fake secret, 1 | Secret header and bot number of the webhook |
| `LIMIT` | 30 | Most messages one bot may send in a calendar second |
| `DRAIN_S` | 900 | Longest wait in `teardown()` for every expected message |

**A morning of absence alerts.** Alerts go out 30 minutes after a sheet is saved (system setting
`absence_alert_delay_minutes`). To load the sender with them, set the setting to `0` on the load database, run
`attendance-morning.js`, and watch the mock (`GET /mock-telegram/messages`) — they go first (priority 1) ahead of
announcements. Put the setting back to `30` afterwards.

CI runs a smoke after results day: 10 schools × 12 linked parents (120 announcement messages, plus the
results-ready messages that results day queued) and 10 webhook updates/s for 20 s.

---

# Report day (`reports-day.js`, S7-T12)

Three things in one script:

1. **The nightly refresh** (`REFRESH=1`, the default). In `setup()` the super admin queues the summary refresh
   (`POST /api/v1/reports/refresh`) and waits for it. The job goes over every active school one by one, so its time
   per school × 10,000 says whether the night run ends **before 06:00**: it starts at 01:00, so the limit is 5 hours.
   Needs `ADMIN_USERNAME` / `ADMIN_PASSWORD` (a SYSTEM_ADMIN).
2. **Officers on report day** (scenario `officers`, the measured load). Province and district officers, directors and
   (with the admin) the ministry each open their dashboard and a page of the enrollment or dropout report (every
   third round the next page). Every one of these reads the summary table only.
3. **A transfer race** (scenario `transfers`, `PAIRS > 0`). For each pair, school A's director asks for `TRANSFERS`
   transfers of A's students to school B (B = one of the last schools, A = B − 3, the same kind of school). Then B's
   director and B's admin accept every one of them **at the same moment**. The slower of the two must get 409 each
   time; `teardown()` checks every transfer is accepted and every student is in B's class exactly once. The students
   stay at B afterwards, so a second run moves other students.

```bash
k6 run -e BASE_URL=http://localhost:8080 -e SYNTH_PASSWORD=... -e ADMIN_USERNAME=... -e ADMIN_PASSWORD=... \
       -e SCHOOLS=100 -e DISTRICTS=1 -e RATE=50 -e DURATION=2m src/infra/load/reports-day.js
```

| Variable | Default | Meaning |
|---|---|---|
| `SCHOOLS` | 10 | Synthetic schools in use: directors `syn.s00001.director` …, province officers `syn.p01.officer` … (1 to 25) |
| `DISTRICTS` | 1 | District officers per province (`syn.d0190.officer`, `syn.d0191.officer` …); only districts with a school ≤ `SCHOOLS` |
| `ADMIN_USERNAME`, `ADMIN_PASSWORD` | — | Super admin: queues the refresh and reads the national dashboard |
| `REFRESH` | `1` | `0`: no refresh in setup (the run on 10,000 schools below) |
| `RATE`, `DURATION`, `VUS` | 10, `1m`, 100 | Dashboard + report rounds per second, how long, virtual users (at most one per reader) |
| `PAIRS`, `TRANSFERS` | 2, 5 | School pairs in the transfer race and transfers per pair (`PAIRS=0`: no race) |
| `JOB_WAIT_S` | 3600 | Longest wait for the refresh |

## Pass / fail

| Threshold | Requirement |
|---|---|
| each dashboard, enrollment and dropout page `p(95) < 200 ms`, `p(99) < 500 ms` | NFR-PERF-02 |
| accept `p(95) < 300 ms`, `p(99) < 800 ms` | NFR-PERF-03 |
| `http_req_failed{phase:work} < 0.1 %`, checks > 99.9 % | NFR-SCALE-01 |
| `refresh_10k_hours < 5` | the nightly refresh of 10,000 schools ends before 06:00 (DB design §8) |
| `transfer_accepted == PAIRS × TRANSFERS`, `transfer_wrong == 0` | each transfer accepted once, never twice (BR-002) |
| no failed login, `empty_area == 0`, every judged request has samples | a run that did no work must not pass (RA-6-04): a dashboard without rows or without "data as of" counts as empty |

The refresh also prints its time per school. That time grows with the students per school, so the projection is
only as good as the data: use the full-size data below, not CI's 30 students.

## The two full-size runs

**Refresh time** — on `sms_load` (100 schools × 300 students, the data of the other load tests), with the admin:

```bash
k6 run ... -e SCHOOLS=100 -e RATE=50 -e DURATION=2m src/infra/load/reports-day.js
```

While it runs, watch the database (`pg_stat_activity`, CPU, I/O): the refresh holds one short transaction per
school, so other users must not wait on it.

**Reads at 10,000 schools** — on a separate database with 10,000 synthetic schools and their summary rows (no
students: the dashboards read only the summary). `--summary` adds one row per school and grade it teaches, for
schools that have none yet:

```bash
SMS_SYNTH_PASSWORD=... node src/infra/testdata/generate.mjs --schools 10000 --teachers 1 --year 2026-2027 \
  --summary --out scale.sql
PGOPTIONS="-c sms.synthetic_ok=yes" psql -d <scale database> -v ON_ERROR_STOP=1 -f scale.sql
k6 run ... -e REFRESH=0 -e PAIRS=0 -e SCHOOLS=10000 -e DISTRICTS=10 -e VUS=300 -e RATE=100 -e DURATION=2m \
  src/infra/load/reports-day.js
```

Do not run a refresh on that database: a school without classes then has no rows and its dashboard is empty.

CI runs a smoke last in the `e2e` job: refresh of the CI data, 10 schools' readers at 5 rounds/s for 30 s, and 2
pairs × 3 transfers. The super admin's password there is the one the E2E set at first login (E2E state file).
