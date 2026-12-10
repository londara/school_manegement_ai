# Synthetic test data (S1-T18, S2-T14, S3-T10)

Generates fake schools, staff, classes and students for **dev, staging and CI only**. Real student or staff data never leaves
production (TEST-PLAN §8).

## What it makes

For `--schools N --teachers T`:

| Item | Count | Marked as synthetic by |
|---|---|---|
| Districts | up to 10 per province (codes `PP90`–`PP99`) | name "ស្រុកសាកល្បង" / "Synthetic District" |
| Communes | 2 per district | name "ឃុំសាកល្បង" |
| Schools | N, spread over the 25 provinces, at most 40 per district | EMIS code `SYN-000001` … |
| Users per school | 1 director, 1 admin staff, T teachers | username `syn.s00001.director`, `.admin`, `.t001` … |
| District / province officers | 1 per district, 1 per province used | `syn.d0190.officer`, `syn.p01.officer` |
| Academic year (with `--students` / `--classes-per-grade`) | `--year` (default 2025-2026); made current only if no year is current | — |
| Staff records | director, admin, each teacher, linked to their login, assigned to the school | staff code `SYN-000001-T001` |
| Classes | `--classes-per-grade` per grade the school teaches (grades 10–12 get a track); homeroom = a teacher | name `7A`, `7B` … |
| Students | `--students` per school, spread over the classes, ACTIVE enrollment, age fits the grade | code `SYN0000010001` |
| Guardians | one main contact per student; every 4th student is a sibling sharing the guardian | Latin name `SYN-G-000001-0001`, phone `000 …` |
| Attendance history (`--attendance-weeks W`, 0–52) | one sheet per class and school day of the W weeks **before today** (Cambodia time, school week setting, no holidays, inside the year), taken at 07:15 by the homeroom teacher; about 5 % of students marked (2 % late, 1.5 % absent with permission, 1.5 % without) | only synthetic schools (`SYN-…`); today is left empty for the load test |
| Scores (`--scores`) | subjects `SYN-KHM` … `SYN-PE` (max 10 in primary, 50 in secondary; Khmer and maths count twice; PE not counted in the average) as the curriculum of each grade / track that has **no curriculum yet**; semesters 1 and 2; the December test and the semester 1 exam; one score sheet per class and subject of each test, entered by the homeroom teacher; scores in quarter points between 30 % and 100 % of the max; about 5 % of students absent | only synthetic schools; no period is locked, so the load test and E2E can still save |
| Parent logins (`--parents`) | one login per synthetic guardian, `syn.s00001.p0001` … (role PARENT, same password as every synthetic user), linked to the guardian record; siblings share a guardian, so about a third of the parents have two children | only synthetic guardians; never re-links a guardian that already has a login |
| Telegram links and announcements (`--telegram`, needs `--parents`) | every second parent login linked to a fake chat (`8000000…`, bot 1 — the mock Bot API) so alerts can be sent; the others stay unlinked to test linking. One announcement to the parents of each school, by its director | never changes a login that already has a chat; the announcement is added once |
| Report summary (`--summary`, S7-T12) | one row of the nightly report summary per school and grade it teaches, for `--year`, with made-up counts (female ≤ total); creates the year if no students are generated. For loading the dashboards at 10,000 schools without 3 million students | only synthetic schools that have no row for the year yet; a refresh replaces them with the real counts (a school without classes then has none) |

- Names are random Khmer names; phone numbers start with `000` (never a real number).
- All users share one password (stored only as an Argon2id hash) and do not have to change it at first login.
- The same `--seed` always gives the same data. Loading twice keeps existing rows.
- The attendance days are worked out when the file is loaded (`now()` in Asia/Phnom_Penh), so a file loaded next week still
  fills the weeks before that day. One statement pair per day keeps each statement small at 10,000 schools.
- 10,000 schools with 20 teachers each → 220,275 users, about 56 MB of SQL, generated in under a second.
- The SQL is streamed to the file school by school, so `--schools 10000 --students 300` (3 million students)
  does not need the whole file in memory. No class S (encrypted) fields are generated.

## Use

```bash
pnpm install
SMS_SYNTH_PASSWORD='choose-a-test-password' node generate.mjs --schools 10 --teachers 20 --students 300 \n  --classes-per-grade 2 --seed 42 --out synthetic.sql

# Load as the table owner (not affected by row-level security). The script refuses to run unless
# sms.synthetic_ok=yes is set, and always refuses a database whose name contains "prod".
PGOPTIONS="-c sms.synthetic_ok=yes" psql -h <host> -U sms_owner -d sms -v ON_ERROR_STOP=1 -f synthetic.sql
```

Staging (TEST-PLAN §8): `--schools 10000 --teachers 20 --students 300 --classes-per-grade 2`.

## Checks

- `pnpm test`: deterministic output, Khmer names, fake IDs, code formats for 10,000 schools, guard and
  escaping. It also checks that the synthetic known-answer sheets match `known-answers.mjs` exactly (S7-T13).
  These sheets are not official: see `src/backend/src/test/resources/known-answer-sheets/README.md`.
- CI (`.github/workflows/ci.yml`, job `e2e`): generates 10 schools with 30 students each, loads them twice
  into PostgreSQL 18 (must be harmless), counts schools, students, enrollments, guardians and the current year,
  logs in as `syn.s00001.director`, then runs the Playwright E2E on that data.
