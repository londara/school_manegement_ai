# L3 prod-gate checklist: School Management System

> **What this is**: the last security gate before a deploy to production (hook level L3, Skill 05 §3). It replaces the generic financial template for this project.
> **Who signs**: the PM, who is the sole approver. Ops and security roles can be added later.
> **When**: before every production deploy. A release that changes only the frontend may skip items 4–8 if they were checked on the previous deploy and nothing in the chart or the secrets changed.
> **Source**: `security/audit-release-1.md` §11, extended with the round 2 fixes (SEC-03, SEC-06, SEC-08, MN-08).
> **Bypass**: never. An item that cannot be met is either fixed or recorded as a PM risk acceptance with a target date (§3 below).

## 1. Checklist

| # | Item | How to check | ✓ |
|---|------|--------------|---|
| 1 | The G3 verdict, the security audit and its re-audit are APPROVE or CONDITIONAL APPROVE. There are 0 open findings with CVSS ≥ 7.0. CI, CodeQL and Trivy are green on the release commit | `reviews/verdict-release-N.md`; the GitHub Actions runs on the release SHA | ☐ |
| 2 | All secrets are in the secret store: JWT key pair, `APP_CRYPTO_KEYS` and active key ID, file-signing key, S3 keys, DB `sms_app` and owner passwords, Redis password, Telegram token and webhook secret (at least 32 characters). Production keys differ from dev and staging | `kubectl get secret` key names only, never values; compare key IDs with staging | ☐ |
| 3 | The bootstrap-admin password has been removed from the Secret after the first start (H-4) | The Secret has no `APP_BOOTSTRAP_ADMIN_PASSWORD` key | ☐ |
| 4 | Swagger is off, `app.telegram.mock.enabled=false`, no `local` or `test` profile is active, and `secureCookie=true` | `helm get values`; `/v3/api-docs` returns 404 | ☐ |
| 5 | NetworkPolicies are on (`networkPolicy.enabled`, `networkPolicy.workerEgress.enabled`). The worker reaches only DNS, the data stores and HTTPS outside private ranges (SEC-03). The data stores are reachable only from the api, worker and migrate pods. The management port is reachable only from monitoring. The worker pod has no JWT private key and no bootstrap password in its environment (CI checks the rendered chart) | `kubectl get networkpolicy`; from a worker pod, a connection to the cloud metadata address must time out | ☐ |
| 6 | The DB uses TLS (`sslmode=verify-full`), Redis uses AUTH, and `DB_URL` keeps `logServerErrorDetail=false` (SEC-07). Otherwise there is a recorded risk acceptance (H-3) | `helm get values`; the Redis `requirepass` is set | ☐ |
| 7 | The TLS certificate is valid for more than 30 days, and HSTS is on in ingress-nginx | `curl -vI https://<host>` | ☐ |
| 8 | Backups are encrypted, a restore has been rehearsed at least once (TM-011), and data stays in Cambodia (ADR-002) | The rehearsal record, with date | ☐ |
| 9 | Only synthetic data is in non-production environments (TM-012). The production database starts empty apart from reference data | The seed scripts that were run | ☐ |
| 10 | The nightly jobs are scheduled and alerting: report refresh (a `report_refresh_runs` row with status `FAILED`, including unreadable class S values, MN-08), retention, and the audit chain check (`AUDIT_CHAIN_CHECK` job; alert when `sms_audit_chain_broken_total` increases, SEC-06) | `select job_type, status, finished_at from jobs` for the last night; the alert rules in Prometheus | ☐ |
| 11 | There is an alert on `sms_telegram_link_paused_total` increasing (SEC-08: someone may be keeping parent linking switched off) | The alert rules in Prometheus | ☐ |
| 12 | Rollback plan: the previous image digest and the Flyway forward-fix plan are written down | The release note | ☐ |
| 13 | Each developer PC has the L1 hook installed (`hooks/pre-commit-gitleaks.sh`), and L2 (`security.yml`, `codeql.yml`) ran on the release commit | `.git/hooks/pre-commit`; the Actions runs | ☐ |
| 14 | The backend sees the real client address behind the data-center load balancer, and a forged `X-Forwarded-For` from outside is ignored (the login limits and login history depend on it; re-review N3-03) | Log in twice from one PC, once with a forged header; `login_history.ip` shows the real address both times | ☐ |

## 2. Sign-off

| Release / commit | Date | PM | Notes |
|---|---|---|---|
| | | | |

## 3. Risk acceptances (items not met)

| Item | Why it is not met | Risk | Target date | PM |
|---|---|---|---|---|
| P-2 National-scale (10,000-school) load test | Needs the data-center cluster, which does not exist yet. The PM decided on 2026-12-14 that it runs before production, not before G3 | Unknown behaviour above pilot and full-size scale | Before production (national rollout) | Decided 2026-12-14 |
| P-3 / SEC-05 Cross-school staff assignment by civil-servant code | Accepted for the pilot (PM, 2026-12-14). Only 1–3 schools; every assignment is audited | A school can attach another school's staff member to itself | Before national rollout: require the other school's approval | Decided 2026-12-14 |
| SEC-10 Account lockout by others | Anyone who knows a username can lock that account for 15 minutes with 6 wrong passwords (deliberate: re-review N3-01 caps guessing at 5 per period). The per-address limit is 300 a minute since P-4, so one address can lock many accounts | A nuisance attacker can stop a teacher or director from logging in for 15 minutes at a time. No data is exposed. The school admin can unlock | Before national rollout: lock by account and address instead of by account only, or add a CAPTCHA after 3 failures | ✅ Accepted by PM 2026-12-14 |
| VS-003 Single L3 approver | The pilot team is one person: the PM signs as PM, security and operations | No separation of duties at the release gate | Before national rollout: add separate security and operations sign-off | ✅ Accepted by PM 2026-12-14 |
| N-05 Chromium without sandbox in the worker | The pilot nodes may not allow user namespaces. The worker has no JWT signing key and limited egress (SEC-03). The report-book HTML is escaped and its CSP blocks all scripts | A Chromium exploit through a crafted page would run as the worker user. **That user still holds the DB app password, the personal-data column key, and the S3 and file-signing keys** (re-review N3-04), so an escape would expose personal data | Try `pdfNoSandbox: false` on the pilot nodes before go-live | ☐ to sign at G3 |

## 4. Still to write (audit §11)

- `security/runbook-key-rotation.md`: JWT every 90 days (two active keys, KM-1), the column key yearly with re-encryption, the file-signing, DB and Telegram keys.
- `security/runbook-incident.md`: a child-data breach. Contain it; revoke sessions with `logout-all` and a permission-version bump; rotate keys; notify schools and parents.
