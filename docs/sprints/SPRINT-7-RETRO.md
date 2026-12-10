# Sprint Retrospective — Sprint 7

> **Sprint**: 7 (weeks 17–18, the last build sprint) · **Log**: [SPRINT-7-LOG.md](SPRINT-7-LOG.md) · **Plan**: [sprint-7-tasks.md](../design/sprint-7-tasks.md)
> **Written**: 2026-12-10 by team-leader (Claude) · **Status**: **Closed on the PM's instruction (2026-12-10)**: unfinished tasks carried over to the Quality phase (weeks 19–21). S7-T08 was then finished in the plain layout on the PM's request, which raises the score from 89.25 to **90.25** (§5). **PM gate passed 2026-12-10**

---

## 1. Sprint summary

| Item | Value |
|---|---|
| Sprint | 7 (weeks 17–18), worked 2026-12-10 |
| Goal | Transfers between schools on one student record, the student's history, national exam results, dashboards with a nightly refresh, audit views and retention, full regression. **Met for everything the team could do alone.** E2E 15 moves a student from school 1 to school 10, and the student turns up on the new school's sheets, in the reports and on the parent's screen. E2E 16 opens the director's and the district officer's dashboards on Android and desktop |
| Planned tasks | 14. **11 done**: T02–T09, T10, T11, T14 (T08 in the plain layout; the district form waits for EXT-010). **T12 partly done**: the script and the CI smoke are done; the full-size runs are carried over. **Carried over to Quality** (§6): T01 and the T12 full-size runs (synthetic password), T13 (official sheet, EXT-001, EXT-002, official report book), T08's form layout (EXT-010) |
| 7-dimension score | **90.25 / 100** (§5); 89.25 at the close-out, before T08. Sprint 6 scored 89.75 |
| Tests | Backend 338, 29 skipped (93.3 % lines / 77.2 % branches on H2; `transfer` 93.8 % / 78.5 %; the export job 92 % / 86 %; PostgreSQL row-level security and the V81/V82 migrations in CI) · frontend 473 (93.9 % / 86.2 %) · E2E 15 and 16 added, all earlier E2E still green on desktop and Android · k6 report-day smoke: dashboards and report pages p95 4–15 ms, accept p95 31 ms, transfer race 6 won / 6 lost / 0 wrong |
| Reviews | Code review **APPROVE WITH FIXES**: M-1 to M-3 and minors m-1, m-2, m-3, m-4, m-5, m-7 and m-8 fixed with tests. m-6 is a PM decision (§4, RA-7-04). Security review **conditional approve**, nothing ≥ CVSS 7.0; SEC-01 to SEC-05 fixed with tests, including the rest of SEC-01 |
| Blocks / escalations | T01 and the T12 full-size runs need the synthetic users' password on `sms_load`: the reset SQL is ready, and only the PM can run it (it needs the database owner's password). T08's form layout waits for EXT-010, T13 for the official documents. Open PM decision: m-6 |

## 2. Keep

- **One student record for life held.** Accepting a transfer adds an enrollment to the same record and moves the current school. The history, guardians and the parent's login follow without copying anything. E2E 15 checks this from every side: the sheets, the reports (−1 / +1, counted once) and the parent's screen.
- **The load smoke checks correctness, not just speed (RA-6-04 applied).** The report-day smoke fails a run that did no work: an empty dashboard, a judged request with no samples, or a race with the wrong number of winners. The teardown checks that each student is in the new class exactly once.
- **Every review finding got a test that fails without the fix.** This covers the history leak, the exam import, the retention of guardian contacts, closed schools in dashboards, BETWEEN_YEARS counting, and the re-enrollment races (m-8).
- **Permissions are named once and used everywhere (m-5).** The menu, the list and the transfer-out button now check the same `TRANSFER_MANAGE` the API checks.

## 3. Problems

| # | Problem | Effect | Root cause |
|---|---|---|---|
| P1 | **The full-size load runs could not be done (third sprint in a row).** S6-T11 moved to S7-T01 and then to Quality; the S7-T12 full-size runs went the same way | Performance at national scale is still only projected from the CI smoke (30 students per school) | The runs need the synthetic users' password and, for loading, the database owner's password. Neither is stored anywhere, and the agent must not look for them |
| P2 | **The external inputs have been missing since Sprint 5** (official score sheet, EXT-001, EXT-002, report book; EXT-010 since Sprint 7) | T13 has carried over three times; T08 shows a plain layout in place of the district form | Not requested from the ministry and district offices early enough |
| P3 | **Two kinds of e2e locator failures** (two "Start import" buttons; the school name appearing twice in the transfer summary) | Two extra CI rounds | Screens gained a second element with the same name; locators were not scoped to their dialog or section |
| P4 | **A wrong requirement ID** (`FR-HIS-001`, which does not exist) in a `// req:` comment | Caught in review | The ID was written from memory, not looked up in REQUIREMENTS-SPEC |
| P5 | **sed edits on CRLF files did nothing**, with no error | Two edits had to be redone | Windows line endings; RA-2-04 says to use the Edit tool for these edits |

## 4. Try — action items

| ID | Action | Owner | Due | Where |
|---|---|---|---|---|
| RA-7-01 | **Unblock the load runs**: run `%USERPROFILE%\.sms-local\sms_load-reset-password.sql` on `sms_load` as the owner, so the agent reads the synthetic password from the local `.env` file. Then run S7-T01 (Telegram 100 schools) and the S7-T12 full-size runs | PM (runs the SQL) + qa-engineer | Quality week 19 | `src/infra/load/README.md` |
| RA-7-02 | Request the external inputs from the ministry and district offices in writing, with a date: official filled score sheet (anonymized), EXT-001, EXT-002, an official report book, EXT-010 district forms, a sample of the official Grade 9 / 12 results | PM | Quality week 19 (needed before G3) | DEV-PLAN §4.3 |
| RA-7-03 | Store the load-test passwords somewhere the PM chooses (a password manager entry or a local untracked `.env`), so a load run never waits for a lookup again | PM | Quality week 19 | ADR-004 |
| RA-7-04 | **PM decision m-6**: while a transfer waits, should school A keep counting the student (BR-061 does not say)? | PM | Before G3 | `ReportRefreshJob` |
| RA-7-05 | E2E locators: always scope to the dialog / section, and use `.first()` only where duplicates are expected | qa-engineer | Quality | `src/frontend/e2e` |
| RA-7-06 | `// req:` IDs are looked up in REQUIREMENTS-SPEC, never written from memory | all developers | now | working agreement |
| RA-6-06 (carried) | Fail startup when the mock Bot API is on outside the local profile | backend-developer | Quality | `TelegramProperties` |
| RA-5-03 (carried) | Local Redis like the servers (Redis 7+/8) | PM + operations | Quality | `src/infra/local/windows/README.md` |
| RA-3-03 (carried) | Deploy ClamAV in the data center | PM + operations | Before pilot | RISK-022 |
| RA-1-06 (carried) | Native-speaker review of the Khmer texts (EXT-011) | PM | Before G3 | `messages_km.properties`, `src/frontend/src/messages/km/` |
| RA-2-04 (kept; slipped, P5) | Multi-line edits and edits on CRLF files only with the Edit tool | Leader | now | working agreement |

## 5. 7-dimension self-evaluation

| Dimension | Weight | Sprint 6 | Sprint 7 | Trend | Note |
|---|---|---|---|---|---|
| Completeness | 20 % | 85 | 80 | ↓ | 11 / 14 tasks done (T08 in the plain layout), T12 partly done; T01, the T12 full-size runs and T13 carried over, with T08's form layout. All of them wait for the PM or for outside inputs |
| Traceability | 15 % | 95 | 95 | = | `// req:` on all new code (one wrong ID corrected, P4); each finding, CI run and decision is in the log with its fix and test |
| Security | 20 % | 90 | 95 | ↑ | Nothing ≥ CVSS 7.0. All five security findings are fixed and tested, including the rest of SEC-01. Temporary passwords now expire (RA-5-06 done) |
| Performance | 10 % | 90 | 90 | = | All smokes are within NFR-PERF-02, and the transfer race is correct. There is no full-size run yet (P1) |
| Readability | 15 % | 90 | 90 | = | Korean and English Javadoc; the reason for each review fix is next to the code |
| Standards | 10 % | 85 | 90 | ↑ | No pushed migration edited (V78–V82 are new); write scopes kept; RA-2-04 slipped only once (P5) |
| Test coverage | 10 % | 95 | 95 | = | Above TEST-PLAN on both sides; E2E 15 and 16; m-8 race tests |
| **Weighted** | | **89.75** | **90.25** | ↑ | **≥ 90** (Skill 04 §6) |

Weighted score: 0.20×80 + 0.15×95 + 0.20×95 + 0.10×90 + 0.15×90 + 0.10×90 + 0.10×95 = 90.25.

**Improvement loop (Skill 04 §6).**

- **Round 1 (before the close-out): 87.25.** Security was 90, with SEC-01 partly open. Completeness was 70, with the deferred minors m-2 and m-8 open.
- **Round 2 (close-out): 89.25.** m-2, m-8 and the rest of SEC-01 were fixed with tests (CI 48506004657). That raised Security to 95 and Completeness to 75.
- **Round 3: 90.25.** On the PM's request, S7-T08 was done in the plain layout the sprint plan allows until EXT-010 arrives (CI 48512134140). Completeness rose to 80.

What remains needs the PM:

- **Completeness:** with T01 and the full-size runs done it would be 90 (92.25 weighted).
- **Performance:** rises to 95 with the full-size runs.

## 6. Carried over to the Quality phase (weeks 19–21)

| Task | What is left | Waiting for |
|---|---|---|
| S7-T01 | Full-scale Telegram run: `sms_load`, 100 schools, results ready, announcements, webhook burst, and a morning of absence alerts | RA-7-01 (synthetic password on `sms_load`) |
| S7-T12 (rest) | Refresh timing on `sms_load` (100 × 300 students), and reads at 10,000 schools (`--summary`) | RA-7-01 |
| S7-T08 (rest) | The export is done in a plain layout; only the district office form layout is left | EXT-010 |
| S7-T13 | The synthetic known answers and the layout checklist are done (2026-12-10, [log](SPRINT-7-LOG.md) close-out). Left: compare against the **official** sheet (`official-sheets/`) and the official report book, and replace the provisional mention bands. The PDF used to drop trailing zeros (5.00 printed as ៥); it was fixed on 2026-12-10 (PM: "please fix it") and now shows 2 decimals, as on the screen | Official filled score sheet, EXT-001, EXT-002, official report book |
| m-6 | Counting a student while a transfer waits | PM decision (RA-7-04) |

The Quality phase already includes a national-scale load test (DEV-PLAN §4.2), so T01 and T12 fit there. T08's form layout and T13 must be done before G3.

## 7. DoD (Skill 04 §9)

- [x] Sprint tasks 100 % done or explicitly carried over: 11 done; T12 partly done; T01, the T12 full-size runs, T13 and T08's form layout carried over to Quality (§6) on the PM's instruction (2026-12-10)
- [x] 7-dimension ≥ 90: **90.25** (§5)
- [x] CI build and tests pass: **all 6 jobs green**, run 48512134140 (backend H2 + PostgreSQL, migrations, testdata, frontend, helm, e2e with E2E 15 and 16, including the Excel download, and the load smokes)
- [x] code-reviewer verdict: APPROVE WITH FIXES; all major and minor findings fixed with tests, m-6 left to the PM
- [x] security-auditor: conditional approve, nothing ≥ CVSS 7.0; SEC-01 to SEC-05 fixed with tests
- [x] Retro written with owners and dates
- [x] PM gate approval: **2026-12-10, 90.25 approved**. Next: the Quality phase (weeks 19–21) with the carry-overs in §6
