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
