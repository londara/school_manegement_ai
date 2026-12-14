# Cutover and Rollback — School Management System

> **Status**: **DRAFT, pending G3**
> **Audience**: whoever deploys the pilot (the PM now; an ops person later)
> **Date**: 2026-12-14 · **Approver**: PM
> **Related**: [RUNBOOK.md](RUNBOOK.md) · [ADR-008 CI/CD](../../docs/design/adr/ADR-008-ci-cd-deployment.md) · [prod-gate checklist](../../security/prod-gate-checklist.md)

## 1. Normal release

The flow is automatic once CI passes on `main`:

```mermaid
flowchart LR
  PR[PR into main] --> CI[CI: backend, testdata, migrations, helm, frontend, e2e]
  CI -->|all green| IMG[Deploy: build 3 images]
  IMG --> SCAN[Trivy scan: HIGH/CRITICAL stop it]
  SCAN --> PUSH[push with SBOM + provenance, scan again by digest]
  PUSH --> MIG[helm upgrade: migrate Job runs Flyway]
  MIG --> ROLL[api / web / worker roll out]
  ROLL -->|pods not ready in 10 min| RB[helm rolls back by itself]
```

| Step | Who | Check |
|---|---|---|
| 1. Pick the window | PM | Saturday 22:00 – Sunday 04:00, not in a report-book week. Tell the schools one day before |
| 2. Prod-gate checklist | PM | All 14 items ticked, signed in its §2 table |
| 3. Merge to `main` | PM | CI green on all 6 jobs |
| 4. Watch the Deploy workflow | PM | Image scan passes, helm finishes without rollback |
| 5. Smoke test | PM | Log in as a test director, open the dashboard, open one class's attendance, and download one report book PDF |
| 6. Watch for 30 minutes | PM | Grafana: 5xx share under 0.1 %, p95 normal, no pod restarts |

## 2. First cutover for a pilot school (proposed, PM to confirm)

1. **One week before**: create the school, its year, classes and staff. Import students with the Excel template, and have the school check the lists.
2. **Data agreement** with the school is signed (PROJECT-PROPOSAL §8, required before the pilot starts).
3. **Accounts**: directors get temporary passwords and must change them at first login. Parent accounts are created from guardians, and each username gets a random 5-character suffix.
4. **Day 1**: attendance only. Paper registers continue in parallel for the first two weeks.
5. **First month end**: scores, calculation and report books, still checked against the paper sheet. Report any difference as a defect.
6. **Go/no-go to drop paper**: the PM decides with the director after one full month with no differences.

## 3. Rollback

| Situation | Action |
|---|---|
| Pods don't become ready | Nothing to do: `--rollback-on-failure` already restored the previous release. Read the logs, fix, and release again |
| Bug found after a successful rollout, **no database change in the release** | `helm -n <ns> rollback school-sms <previous revision>` (see `helm history school-sms`). Takes about 2 minutes |
| Bug found after rollout, **the release had a migration** | Flyway migrations only move forward, and an applied migration is never edited (CI checks the checksums). `helm rollback` of the app is safe only if the previous code still works with the new schema. **Proposed rule** (not yet a written project rule): a release may add columns and tables but never drop or rename them; drops wait for the next release. Fix wrong data with a **new** migration |
| Data damaged | Stop writes: scale `api` and `worker` to 0. Restore with point-in-time recovery to just before the damage, into a new database. Check it, then switch PgBouncer to it. Target 4 hours (RTO), at most 5 minutes of lost writes (RPO). **Until continuous WAL archiving exists (RUNBOOK §6 item 2), only the daily backup can be restored, so up to 24 hours of writes can be lost**; restore it as the [backup README](../../src/infra/backup/README.md) describes |
| Total data-center outage | Restore at the second site from the backup copy (ADR-002). Tell the schools by Telegram announcement or by phone. Paper registers are the fallback for attendance |

## 4. After any rollback

- Write a short postmortem from the incident template. Record the cause, the time with no service, the data affected and the fix.
- Add a test that would have caught it before the next release.
