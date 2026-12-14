# Security Audit Report — Release 1 (Quality phase, before G3)

> **Author**: security-auditor agent (Validation Team Leader)
> **Date**: 2026-12-14
> **Target**: branch `dev` at `a9dbbf6` (Sprints 1–7). Covers the backend, frontend, Helm chart, Dockerfiles and CI workflows.
> **Method**: read-only code review against OWASP Top 10 (2021), the threat model (`docs/design/threat-model.md`) and ADR-004/005/006/009/010/011. No builds or tests were run (another agent was building), no servers were started and no databases were touched. `gh` was used read-only.
> **Verdict**: **REJECT**. One blocking finding (SEC-01, CVSS 8.3, privilege escalation) goes back to Skill 4. Everything else is CONDITIONAL; see §10.

---

## 1. Audit scope

| Area | What was read |
|------|---------------|
| Source code | `src/backend/src/main/java/kh/sms/**` (202 files): auth, shared/security, shared/db, people, family, history, transfer, exam, scores, report, jobs, communication/telegram, audit, retention. `src/frontend/src/**`: login, api client, headers |
| Database | Flyway `db/migration` V1–V82 and `db/seed` V50–V51: row-level security (RLS) policies, grants, retention functions |
| Configuration | `application*.yml`, `src/frontend/next.config.ts` |
| Infrastructure | `src/infra/helm/school-sms/**` (values, templates, NetworkPolicy, ingress), `src/backend/Dockerfile`, `src/frontend/Dockerfile`, `src/infra/local` |
| CI / supply chain | `.github/workflows/{ci,security,codeql,deploy}.yml`, Dependabot, latest `gh run` results, open code-scanning alerts |
| Security hooks | L1 `hooks/pre-commit-gitleaks.sh` + `hooks/gitleaks.toml`; L2 `security.yml` + `codeql.yml` (`hooks/ci-security-auditor.yml` is the template); L3 `hooks/prod-gate-checklist.md` |
| External channels | Telegram Bot API (webhook + sender), headless Chromium for PDFs, SeaweedFS/S3 file store, ClamAV, PostgreSQL via PgBouncer, Redis |

Not in scope: there is no MQ, TCP, SFTP or card data. Findings already fixed in Sprints 1–7 (`docs/sprints/*`) are not reported again. None of them was found broken again.

## 2. OWASP Top 10 (2021) review

| ID | Item | Result | Notes |
|----|------|--------|-------|
| A01 | Broken Access Control | **FAIL** | **SEC-01**: an admin at one school can reset the password of a higher-ranked user and take over the account. **SEC-05**: staff records from other schools can be pulled in by civil-servant code. **SEC-02**: open redirect after login. Otherwise access control is strong: three layers (permission → scope → RLS), 404 outside the scope, family checks, per-owner jobs and files, teacher-assignment checks on scores and attendance, and transfers that read across schools only after a check |
| A02 | Cryptographic Failures | PASS (with notes) | Argon2id passwords. ES256 JWT. Refresh tokens stored as SHA-256. AES-256-GCM with AAD on class-S columns. HttpOnly, Secure, SameSite cookies with `__Host-` / `__Secure-` prefixes. Notes: the database URL has no TLS (H-3), and JWT key rotation does not match ADR-004 (KM-1) |
| A03 | Injection | PASS | All user input reaches SQL as bound parameters; the only fragments built in code are constants or generated `?` lists. Report-book and export HTML is escaped and has `default-src 'none'`. There is no CSV export, and Excel cells are written as plain strings or numbers. JSON logs (ECS) stop CR/LF log injection. No React XSS sink was found |
| A04 | Insecure Design | PARTIAL | SEC-01 is a design gap in the rank rule: TM-018 covered *granting* roles but not *acting on* higher-ranked accounts. SEC-10: predictable usernames combined with a hard lockout |
| A05 | Security Misconfiguration | PASS (with notes) | Hardened pods: non-root, read-only root filesystem, all capabilities dropped, seccomp, no service-account token. Management port 8081 is never routed. Swagger is off by default. Error details are hidden. Security headers are present. Notes: CSP allows `'unsafe-inline'` for scripts (H-1); no egress NetworkPolicy (SEC-03) |
| A06 | Vulnerable and Outdated Components | **CONDITIONAL** | Trivy, gitleaks and dependency review passed on `main` (2026-12-08) and on Dependabot PR #9. **`dev` (Sprints 5–7, 55 commits) has never been scanned by Trivy or gitleaks** (SEC-04b). Open Dependabot PRs #5, #7, #8 and #9 are not merged |
| A07 | Identification and Authentication Failures | PASS (with notes) | Lockout 5 / 15 min. Login rate limits per IP and per username. Same timing for unknown users. Refresh rotation with reuse detection. Permission version on every request. Temporary passwords: 12 characters, 72-hour expiry, forced change. Telegram reset: 6 digits, 5 tries, 10 min, 3 per hour. Note: SEC-10 |
| A08 | Software and Data Integrity Failures | PARTIAL | Actions are pinned by SHA, and SBOM and provenance are produced. But the Chrome download has no checksum, base images are not pinned by digest, and the pushed image is rebuilt after the scan (SEC-04) |
| A09 | Security Logging and Monitoring Failures | PARTIAL | Audit records are written in the same transaction, the table is append-only for the app role, there is a per-school daily hash chain, and sensitive reads are audited. But **the chain is never verified** (SEC-06), and database error details can put personal data in logs (SEC-07) |
| A10 | Server-Side Request Forgery (SSRF) | PASS | The only outbound URL is fixed (`app.telegram.api-base-url`). Chromium renders only server-built HTML with `default-src 'none'` and `--no-proxy-server`. No endpoint takes a user URL |

## 3. Secrets and credentials

| Item | Check | Result |
|------|-------|--------|
| Hard-coded secrets | `git grep` for key, token and password patterns. `git log --all -S "PRIVATE KEY-----"` found nothing. No `.env`, `.pem`, `.key` or `.p12` was ever committed. GitHub secret-scanning alerts: 0 | **0 found**. The local and test profiles contain only placeholder or mock values, such as the local mock Telegram secret |
| Secrets kept outside the code | `application.yml` | PASS. DB, owner, Redis, JWT, column, file-signing, S3 and Telegram values come only from the environment or the secret store. The app refuses to start without the JWT or column keys, except in local/test profiles |
| `.gitignore` | | PASS. Covers `.env*`, `*.pem`, `*.key`, `*.p12` and `.claude/settings.local.json` |
| Secret store | Helm `secretKeyRef` | PASS. Only the migrate Job receives the owner password. Notes: the Telegram secrets are not wired in the chart (H-2), and the bootstrap-admin password stays in the pod environment after first use (H-4) |
| Key rotation | ADR-004 | **GAP (KM-1)**. ADR-004 promises two active JWT keys during a 90-day rotation, but `JwtConfig.jwtDecoder` accepts one key only. Column keys do support several key IDs, but no re-encryption job exists. No key-rotation runbook exists |

## 4. Personal data (children's data)

| Item | Result | Basis |
|------|--------|-------|
| Personal data classes | Done | ADR-004 §2.1: class S (ethnicity, disability, ID Poor), class P (names, date of birth, guardians, phones, attendance, scores), class O (audit, login history) |
| AES-256-GCM | PASS for class S | `shared/security/ColumnCrypto.java`: random 96-bit IV, 128-bit tag, AAD, key ID stored with the value. Class P is protected by RLS and access checks, not column encryption (ADR-004 decision) |
| Masking in logs | PASS (with SEC-07) | Codes, tokens and passwords are never logged, and phone numbers are masked in audit and admin views. SEC-07: PostgreSQL error detail ("Failing row contains …") can carry a whole student row into job error logs |
| Masking on screen and in API responses | PASS | Phones are masked in lists. Sensitive fields need `STUDENT_SENSITIVE_VIEW`, and every read is audited (`READ_SENSITIVE`, `StudentService.java:258`). A rejected or cancelled transfer hides the date of birth from the receiving school |
| Deletion | PASS for operational data | `retention/RetentionJob.java` runs nightly: notifications, login history, sessions, one-time codes and files after 30 days, and guardian contact 365 days after the last linked student leaves. Audit-log archive (2 years) and deletion (5 years) from ADR-005 #6 are not built yet; the first is due in 2028 |
| Data in transit inside the cluster | **Not verified** | `DB_URL` has no `sslmode` (H-3). PostgreSQL, PgBouncer, Redis and SeaweedFS are outside this chart |

## 5. External channel authentication

| Channel | Authentication | Check |
|---------|----------------|-------|
| Telegram webhook (inbound) | Secret header compared in constant time; repeated updates dropped for 24 h; private chats only | PASS. Minimum secret length is not enforced (I-2). TM-003's "Telegram IP allow-list" is not implemented; the secret alone is acceptable |
| Telegram Bot API (outbound) | Bot token over HTTPS to a fixed base URL | PASS. The token never reaches logs |
| File downloads `/api/v1/files/{id}` | Signed link (per file, per user, per expiry; key ≥ 32 bytes; 15 min) **and** a session, with ownership or report-book sharing re-checked (RLS `files`) | PASS. Always `attachment`, server-set content type, cleaned file name, path-traversal guard |
| Background jobs `/api/v1/jobs/{id}` | Owner only (`JobQueue.java:128` plus the `jobs_owner` RLS policy) | PASS |
| PostgreSQL | Password from the secret store; least-privilege `sms_app` with RLS; owner role only in the migrate Job | PASS for roles. TLS not configured (H-3) |
| Redis | Optional password | NOTE (H-3) |
| ClamAV | Uploads are refused if the scan cannot run | PASS |

## 6. Audit log

| Item | Check |
|------|-------|
| Key events recorded | PASS. Covers logins, password resets, role changes, user changes, transfers, scores, locks, publications, national exams, sensitive reads, Telegram link codes and retention counts, all in the same transaction (`Propagation.MANDATORY`) |
| Retention (5 years, ADR-005) | NOT BUILT YET. Monthly partitions exist; archive and deletion jobs are missing (not due until 2028) |
| Integrity (hash chain) | **FAIL (SEC-06)**. The chain is written (`AuditService.record`), but `AuditService.verifyDay` has no caller outside a unit test, so there is no nightly check and no alert (ADR-005 #5, TM-013). The app role has `INSERT` + `SELECT` only (V60), which is good |
| Access control | PASS. `AUDIT_VIEW`, filtered to the caller's schools, with masked values (`AuditViewService.java:146-165`) |
| Time | PASS. Database `clock_timestamp()` read under the chain lock |

## 7. Security hooks (L1 / L2 / L3)

| Level | Tool | Status |
|-------|------|--------|
| L1 (pre-commit) | gitleaks 8.18.0 through `hooks/pre-commit-gitleaks.sh` (default rules, `hooks/gitleaks.toml` → `useDefault = true`) | **ACTIVE on this PC**: `.git/hooks/pre-commit` is a local wrapper that runs the harness script. It is not version-controlled, so each new clone must install it. Weakness: the bypass accepts any file containing the word `APPROVED` (`pre-commit-gitleaks.sh:41-49`), so the approval can be forged. That is acceptable only if L2 rescans |
| L1 (pre-commit) | semgrep | Not used |
| L2 (CI) | gitleaks (full history), Trivy fs (vuln / secret / misconfig, HIGH+CRITICAL blocks), SBOM, dependency review (`security.yml`) | **PASS on `main` only.** Triggers: `pull_request`, `push` to `main`, weekly schedule. **They do not run on pushes to `dev`.** `dev` is 55 commits ahead of `main`; the last runs on `main` were 2026-12-08 (Sprint 4). The weekly schedules have never fired (`gh run list --event schedule` is empty). Sprints 5–7 code (Telegram, PDF, transfers, exports, family, national exam) has had no CI secret, dependency or misconfiguration scan |
| L2 (CI) | CodeQL `security-extended`, Java + JS/TS (`codeql.yml`) | Same triggers. The last `main` run passed with 2 open alerts, both triaged below as false positives. A manual `workflow_dispatch` run on `dev` (49188671473) was still running at audit time |
| L2 (CI) | Image scan (Trivy in `deploy.yml`) | Runs on deploy from `main`. The scanned image is not the pushed one (SEC-04) |
| L2 (CI) | security-auditor agent | This report |
| L3 (prod-gate) | Checklist with human sign-off | **No project-specific checklist exists.** `hooks/prod-gate-checklist.md` is the generic harness template. It is in Korean, written for financial systems (electronic-finance rules, PCI, 7-year logs), and refers to files this project does not have. A project version is proposed in §11 |

### CodeQL alert triage

| Alert | Location | Conclusion | Evidence |
|-------|----------|------------|----------|
| #2 `java/spring-disabled-csrf-protection` (high) | `src/backend/src/main/java/kh/sms/auth/security/SecurityConfig.java:79` (the `.csrf(AbstractHttpConfigurer::disable)` call is at line 87 on `dev`) | **FALSE POSITIVE** | See the explanation after this table |
| #1 `java/concatenated-sql-query` (high) | `src/backend/src/test/java/kh/sms/db/PostgresMigrationTest.java:267` | **FALSE POSITIVE** | Test code only. The concatenated values (`student`, `classA`, `classB`, `schoolA`, `schoolB`) are `long` IDs the test read back from its own inserts, plus string literals. It runs only against the throw-away CI database. Dismiss as "used in tests", or exclude `src/test/**` from this query |

**Why alert #2 is a false positive.**

1. Both tokens travel in cookies. The access token is in `__Host-sms_at` (HttpOnly, Secure, SameSite=Lax, path `/`). The refresh token is in `__Secure-sms_rt` (HttpOnly, SameSite=Lax, path `/api/v1/auth`) (`SessionCookies.java:57-61,142-150`). So CSRF is a real risk, and protection is needed.
2. The built-in CSRF is disabled on purpose and replaced by a hand-registered double-submit `CsrfFilter`, placed before `BearerTokenAuthenticationFilter` (`SecurityConfig.java:61-79,88`). It uses a `CookieCsrfTokenRepository` cookie (Secure, SameSite=Lax).
3. That filter requires the token on every non-safe method, including `/auth/login`, `/auth/refresh`, `/auth/logout` and the password-reset endpoints. There are only two exceptions:
   - Requests with `Authorization: Bearer`. The resolver uses the header **instead of** the cookie when it is present (`CookieOrHeaderTokenResolver.java:24-28`), so a cookie never authenticates these requests. A cross-site page cannot add an `Authorization` header without a CORS preflight, and no CORS is configured.
   - The Telegram webhook, which is authenticated by its own secret header.
4. The frontend sends `X-XSRF-TOKEN` on unsafe methods (`src/frontend/src/lib/api.ts`).
5. The regression test `AuthFlowIntegrationTest.loggedInCookieRequestsWithoutCsrfTokenAreRejected` (line 278) proves that a logged-in cookie request without the token is refused.
6. Recommended action: dismiss the alert as "false positive" with a link to this report. Also put a `// lgtm` / `codeql` suppression comment above line 87 that names the custom filter.

## 8. Regulation and compliance

The Korean financial items in the template do not apply. This is a school system for Cambodia, not a financial system. The applicable regime is the protection of children's personal data, access control, audit logging and key management, as set out in ADR-004, ADR-005 and the CONST-LEGAL requirements.

| Rule | Applies | Result |
|------|---------|--------|
| Korean Electronic Financial Supervision Regulation (전자금융감독규정) | N | N/A |
| Korean Personal Information Protection Act (개인정보보호법) | N | N/A. The project equivalent is ADR-004 / CONST-LEGAL (children's data), assessed in §4 |
| Korean Credit Information Act (신용정보법) | N | N/A |
| ISMS-P | N | N/A |
| PCI-DSS | N | N/A. No card data |
| Korean Financial Security Institute (금융보안원) guide | N | N/A |
| **ADR-004: children's personal data** (collect the minimum, keep it in Cambodia, three access layers, encryption, no personal data in logs or caches, deletion schedule) | Y | **PARTIAL**: SEC-01 breaks the access layer; SEC-07 affects "no personal data in logs" |
| **ADR-005: audit logging** (append-only, hash chain verified nightly, 5 years) | Y | **PARTIAL**: SEC-06 |
| **ADR-006: authentication** (90-day JWT key rotation with two keys) | Y | **PARTIAL**: KM-1 |
| **TM-018 "Director grants SUPER_ADMIN / wrong scope"** | Y | **FAIL** for password reset and edit of higher-ranked accounts (SEC-01) |

## 9. Findings

CVSS v3.1 base scores. **≥ 7.0 blocks the release.** Every finding was checked against the code. All paths are repository-relative; backend Java paths are shortened to `…/kh/sms/…`, meaning `src/backend/src/main/java/kh/sms/…`.

### CRITICAL (≥ 9.0)

None.

### HIGH (7.0 – 8.9), blocking

#### SEC-01: A school admin can take over higher-ranked accounts through password reset or edit

- **CVSS 8.3**, `CVSS:3.1/AV:N/AC:L/PR:L/UI:N/S:U/C:H/I:H/A:L`
- **OWASP**: A01 / A04. Threat model TM-018.

**Where**

- `…/kh/sms/auth/application/UserAdminService.java`:
  - `resetPassword` (391-404)
  - `update` (296-327)
  - `unlock` (413-418)
  - `logoutEverywhere` (428-432)
- All four rely only on `requireVisible` (516-534). `requireVisible` treats a target as "visible" when the target has **any** role at **any** school in the caller's scope.
- The rank rule (`checkGrant`, 436-475: "nobody acts above their own rank") is applied only when roles are **given or removed**. Resetting a password, editing a user, unlocking and forcing logout never compare ranks.
- Seed `V51__seed_roles_permissions.sql:62,68`: `USER_MANAGE` is held by `SCHOOL_DIRECTOR` (rank 50) and by `SCHOOL_ADMIN` (rank 40, a clerical role).
- The tests (`UserAdminIntegrationTest.java:270-281`) cover only "an admin cannot reset **their own** password". Nothing tests resetting a higher-ranked user.

**Attack scenario**

1. Mr. A has `SCHOOL_ADMIN` at school X. He calls `POST /api/v1/users/{directorId}/reset-password` with the ID of school X's director.
2. `requireVisible` passes, because the director has a role at X. The server returns a fresh temporary password in the response (`WithPassword.temporaryPassword`) and ends the director's sessions.
3. A logs in as the director, sets a new password and now holds the director's rights: `AUDIT_VIEW`, score approval and unlock, publication, calendar.
4. The same works against **any multi-role user** who also holds any role at school X:
   - a district or provincial officer who also teaches at X;
   - a super admin given a school role for the pilot.

   Taking over such an account gives district-, province- or nationwide access to children's records, and for a super admin, every permission.
5. `PATCH /users/{id}` likewise lets a lower-ranked admin disable (`active=false`) or change the phone and email of those accounts.
6. Each step is audited (`RESET_PASSWORD`). Detection comes after the fact; nothing prevents it.

**Fix (Skill 4)**

1. Add `requireNotAbove(caller, target)`. Compute the target's highest role rank over **all** of the target's roles. If it is greater than or equal to the caller's rank, return `403 ROLE_NOT_ALLOWED`; equal rank should also be refused for reset and disable. Call it in `resetPassword`, `update` (at least for the `active`, `phone` and `email` fields), `unlock` and `logoutEverywhere`.
2. A caller without nationwide scope must also be refused when **any** of the target's roles lies outside the caller's scope. Today one in-scope role makes the whole account visible.
3. Add integration tests:
   - school admin → director: 403;
   - director → a user who also holds a DISTRICT role: 403;
   - director → a teacher: still 200.

### MEDIUM (4.0 – 6.9), not blocking; fix or accept before the national rollout

#### SEC-02: Open redirect after login with a control character

- **CVSS 6.1**, `CVSS:3.1/AV:N/AC:L/PR:N/UI:R/S:C/C:L/I:L/A:N`
- **Where**: `src/frontend/src/app/login/login-form.tsx:23-26` (`safeNext`), used at line 52.
- **Attack scenario**:
  1. An attacker sends a parent or teacher the link `https://<host>/login?next=/%09/evil.example/login`.
  2. `URLSearchParams` decodes `%09` to a TAB, so the value becomes `"/\t/evil.example/login"`. It passes all three `startsWith` checks.
  3. The WHATWG URL parser strips the TAB, which leaves `//evil.example/login`. The router treats that as an external URL.
  4. The victim really logs in, lands on a look-alike page, and is asked for the password again (credential phishing).
  5. The tests (`login-form.test.tsx:25-30`) have no case for TAB, CR or LF.
- **Fix**: resolve the value with `new URL(raw, location.origin)` and require `url.origin === location.origin`. Then return `pathname + search + hash`. Alternatively, refuse any value that contains `\x00-\x20` or `\`. Add tests for `%09`, `%0A` and `%0D`.

#### SEC-03: Chromium gets every backend secret, may run without a sandbox, and the worker has no egress limit

- **CVSS 6.3**, `CVSS:3.1/AV:L/AC:H/PR:L/UI:N/S:U/C:H/I:H/A:N` (defence in depth)
- **Where**:
  - `…/kh/sms/shared/pdf/ChromiumPdfRenderer.java:71`: `new ProcessBuilder(...)` without `environment().clear()`, so the child process inherits the worker's environment.
  - Lines 111-112: `--no-sandbox` when `pdfNoSandbox` is on (`values.yaml`, `worker.yaml:45`).
  - `src/infra/helm/school-sms/templates/_helpers.tpl:42`: the worker receives `DB_PASSWORD`, `APP_SECURITY_JWT_PRIVATE_KEY`, `APP_CRYPTO_KEYS`, `APP_FILES_SIGNING_KEY` and the S3 keys.
  - `templates/network.yaml:23,41,65`: `policyTypes: [Ingress]` only.
- **Attack scenario**:
  1. Report-book HTML contains text typed by staff. It is escaped, and the page CSP is `default-src 'none'`, so this cannot be exploited today.
  2. If a Chromium renderer bug is ever reached, code in the unsandboxed browser can read `/proc/self/environ`.
  3. From there it can steal the ES256 private key and mint a super-admin token, steal the AES column key and decrypt class-S data, and use the database password.
  4. With no egress policy, it can send all of this out.
- **Fix**:
  1. Clear the child environment and pass only `PATH`, `HOME`, `LANG` and `XDG_*`.
  2. Remove the JWT private key and the bootstrap-admin variables from the worker if the worker does not need them.
  3. Add an egress NetworkPolicy for the worker. Allow only DNS, PgBouncer, Redis, SeaweedFS, clamd and `api.telegram.org:443`.
  4. Add `--blink-settings=scriptEnabled=false`.
  5. Keep the sandbox on wherever the node allows it.

#### SEC-04: Supply chain gaps and an unscanned `dev` branch

- **CVSS 6.6**, `CVSS:3.1/AV:N/AC:H/PR:H/UI:N/S:U/C:H/I:H/A:H`
- **Where**:
  - `src/backend/Dockerfile:43-45`: chrome-headless-shell is downloaded with no SHA-256 check.
  - Base images are pinned by tag, not digest: `src/backend/Dockerfile:8,18` and `src/frontend/Dockerfile:6,15`.
  - `src/frontend/Dockerfile:8`: `npm install -g pnpm@…` has no integrity check.
  - `.github/workflows/deploy.yml:59-85`: the workflow builds, scans, then **builds again** to push, so the pushed digest is not guaranteed to be the scanned one.
  - (b) `security.yml` and `codeql.yml` do not run on `dev` (see §7).
- **Attack scenario**: if the Chrome-for-Testing bucket or a base-image tag is replaced, the worker image runs attacker code, and with SEC-03 that code holds every secret. Separately, a vulnerable library added in Sprints 5–7 would not be noticed before release.
- **Fix**:
  1. Store the Chrome checksum in the repository and verify it.
  2. Pin images by `@sha256`; Dependabot can keep the digests updated.
  3. Push the image that was scanned, or scan the pushed digest.
  4. **Before G3**: run `security.yml` on `dev` with `workflow_dispatch`, read the CodeQL `dev` results, and add `dev` to `push.branches`. Find out why the schedules never fire.
  5. Merge or re-scan Dependabot PRs #7, #8 and #9.

#### SEC-05: Any school's staff manager can pull in another school's staff record by civil-servant code

- **CVSS 5.4**, `CVSS:3.1/AV:N/AC:L/PR:L/UI:N/S:U/C:L/I:L/A:N`
- **Where**: `…/kh/sms/people/application/StaffService.java:371-377`. `assign(schoolId, null, staffCode, …)` looks up the code nationwide with system scope, inserts an assignment, and returns `StaffDetail`: date of birth, phone, qualification and all assignments.
- **Attack scenario**:
  1. A director or school admin with `STAFF_MANAGE` at school X enters the civil-servant ID of a teacher at school Y. These IDs are not secret.
  2. The teacher now appears in X's staff list, and X can read and edit the teacher's personal record.
  3. School Y does not have to agree, and the teacher is not told.
  4. This was a deliberate Sprint 2 design ("transfer in by code", `SPRINT-2-LOG.md:72`), but it was never risk-accepted.
- **Fix**: require the current school to release the staff member, or a transfer request the way student transfers work. Until confirmed, return only the name. Otherwise, record a PM risk acceptance.

#### SEC-10: Predictable usernames combined with a hard lockout let anyone lock out parents and students

- **CVSS 5.3**, `CVSS:3.1/AV:N/AC:L/PR:N/UI:N/S:U/C:N/I:N/A:L`
- **Where**:
  - `…/kh/sms/people/application/FamilyAccountService.java:104`: the default parent username is `"p" + guardianId`, a sequential ID.
  - Line 144: the default student username is the lower-cased student code.
  - `…/kh/sms/auth/application/LoginService.java:121,128`: 5 wrong passwords lock the account for 15 minutes, and the right password is refused while it is locked.
  - `AuthController.java:179-180`: the limits are 20 attempts per minute per IP and 5 per minute per username.
- **Attack scenario**: from a few IP addresses, an attacker walks `p1, p2, p3…`, sending 5 wrong passwords to each. This keeps thousands of parent accounts locked during report-book week, and repeating it every 15 minutes keeps them locked.
- **Fix**:
  - Use a random default username suffix.
  - Replace the hard lock with progressive delay, or lock only per source IP plus username.
  - Keep the per-username rate limit.
  - Add an alert on a high rate of `LOCKED` entries in login history.

### LOW (0.1 – 3.9)

| ID | CVSS / vector | Location | Finding | Recommendation |
|----|---------------|----------|---------|----------------|
| SEC-06 | 2.2 `CVSS:3.1/AV:N/AC:H/PR:H/UI:N/S:U/C:N/I:L/A:N` | `…/kh/sms/audit/AuditService.java:113` (`verifyDay` has no production caller; no job type exists for it) | The audit hash chain is written but never verified, contrary to ADR-005 #5 / TM-013. Someone with database-owner access could change or remove audit rows (for example, a director's score unlock) and nothing would alert. The chain is also unkeyed SHA-256 and restarts every day, so even when verified it cannot detect a truncated tail or a fully recomputed day | Add a nightly `AUDIT_VERIFY` job with the retention run, plus metric and alert. Anchor each day's last hash outside the database (for example, write it to the log or object storage) |
| SEC-07 | 2.2 `CVSS:3.1/AV:N/AC:H/PR:H/UI:N/S:U/C:L/I:N/A:N` | `…/kh/sms/jobs/JobWorker.java:226`; `…/kh/sms/shared/error/GlobalExceptionHandler.java:180`; `values.yaml:22` (`DB_URL`) | The full exception is logged. PostgreSQL error detail can contain the failing row (name, date of birth, guardian phone), which then goes to Loki, where ops staff can read it and the retention rules do not reach it | Add `?logServerErrorDetail=false` to `DB_URL` (Helm and the `application.yml` default) |
| SEC-08 | 3.7 `CVSS:3.1/AV:N/AC:H/PR:N/UI:N/S:U/C:N/I:N/A:L` | `…/kh/sms/communication/application/TelegramLinkService.java:247-263` | After 300 wrong link codes in an hour, linking pauses for the whole bot. About 15 Telegram accounts can keep parent linking switched off nationwide. This was an accepted trade-off (review F1) | Add a metric and alert on the pause. Consider a per-code limit or a shorter pause |

### Informational and hardening (no CVSS)

| ID | Location | Note |
|----|----------|------|
| KM-1 | `…/kh/sms/auth/security/JwtConfig.java` (`jwtDecoder`, a single `ECKey`) | ADR-004 says "JWT keys rotated every 90 days (two active keys)", but only one verification key is supported. The impact is small: access tokens live 15 minutes, and refresh tokens are opaque and stored in the database. Support a list of public keys selected by `kid`, and write `security/runbook-key-rotation.md` covering JWT, column (with re-encryption job), file-signing, DB and Telegram keys |
| H-1 | `src/frontend/next.config.ts:18` | CSP `script-src 'unsafe-inline'`. No XSS sink was found. Move to a nonce-based CSP |
| H-2 | `src/infra/helm/school-sms/templates/_helpers.tpl:42,60` | The Telegram token and webhook secret are not wired in the chart. The webhook fails closed (401), but Telegram password reset will not work on a Helm deployment |
| H-3 | Helm chart | PostgreSQL, PgBouncer, Redis, SeaweedFS and ClamAV are outside the chart. There is no default-deny NetworkPolicy for them, `REDIS_PASSWORD` is optional and `DB_URL` has no TLS. Make these prod-gate items (§11) |
| H-4 | `_helpers.tpl:60` | The bootstrap-admin password stays in the pod environment after first use. Remove it from the Secret after the first deploy (runbook step) |
| H-5 | `hooks/pre-commit-gitleaks.sh:41-49` | The L1 bypass approval can be forged (any file containing `APPROVED`) |
| I-1 | `…/kh/sms/org/api/ReferenceController.java:128-131` | The location CSV import has no body-size cap. It is only reachable by `SYSTEM_ADMIN` |
| I-2 | `…/kh/sms/communication/telegram/TelegramProperties.java:60` | No minimum length for the webhook secret. Require at least 32 characters at startup |
| I-3 | `StudentService.java:226-229` (and the staff, school, user and transfer searches) | `%` and `_` are not escaped in `LIKE`. This is not injection, but it can widen searches within the caller's scope |
| I-4 | `deploy.yml` | `workflow_dispatch` can deploy any ref to dev. Add a protection rule on the `dev` environment |

### Rejected false positives

| Candidate | Why rejected |
|-----------|--------------|
| CodeQL #2 CSRF disabled | A custom double-submit `CsrfFilter` is installed and tested (§7) |
| CodeQL #1 concatenated SQL | Test code; the values are `long` IDs (§7) |
| `/actuator/**` is `permitAll` on 8080 | Actuator is served only on management port 8081, which the ingress never routes and the NetworkPolicy limits to the monitoring namespace |
| Swagger / `api-docs` is `permitAll` | Off by default (`springdoc.*.enabled: false`). Returns 404 unless switched on |
| `/mock-telegram/**` is `permitAll` | The controller exists only with `app.telegram.mock.enabled` **and** a local/test profile (`MockTelegramApiGuardTest`) |
| IDOR on `/api/v1/jobs/{id}` | Owner check in code plus the `jobs_owner` RLS policy |
| IDOR on `/api/v1/files/{id}` | Signed link plus session plus ownership or sharing re-check |
| Reading across schools in history, transfers and national exams through `SystemReads` / `SystemWrites` | Every call site checks permission and school scope in the user's own transaction first (`HistoryService.java:244-263,335-338,494-497`; `TransferService.java:514,559-565,673-693`; `NationalExamService.java:179-191,207-209,300-312`) |
| Report export runs with system scope | The area is checked when the export is requested (`ReportService.exportScope:490-507`); the job only pages that checked area |
| Parent and student access to another child | `familySees` (`ReportBookService.java:622-634`) plus the V73 family RLS policies; outsiders get 404 |
| A guardian login reset by one school taking over a parent whose other child is elsewhere | `requireAllChildrensSchools` (`FamilyAccountService`) requires scope over every child's school |
| Idempotency-key replay across users | The key is stored per user (`IdempotencyFilter.java:98-99`) |
| CSV/Excel formula injection | There is no CSV export, and Excel cells are written as plain values. Imports ignore formula cells |
| Password-reset code brute force | 6 digits, 5 tries per code, 3 codes per hour and 6 per day, and an IP limit. About 30 guesses a day out of 10⁶ |
| X-Forwarded-For spoofing of rate limits | `forward-headers-strategy: native` trusts only internal proxies, and ingress-nginx replaces the header by default |
| `localStorage` tokens | Only the locale is stored; tokens are HttpOnly cookies |

## 10. Verdict

| Item | Result |
|------|--------|
| Findings with CVSS ≥ 9.0 | 0 |
| Findings with CVSS ≥ 7.0 | **1** (SEC-01, 8.3) |
| Medium findings | 5 (SEC-02, SEC-03, SEC-04, SEC-05, SEC-10) |
| Low findings | 3 (SEC-06, SEC-07, SEC-08) |
| Breaches of project rules | ADR-004 access layer (SEC-01); TM-018 (SEC-01); ADR-005 #5 (SEC-06); ADR-004 key rotation (KM-1) |
| **Overall verdict** | **REJECT**: back to Skill 4 for SEC-01 |

**Conditions to re-audit to CONDITIONAL APPROVE or APPROVE:**

1. SEC-01 is fixed, with the three integration tests in §9.
2. `security.yml` and CodeQL are run on the fixed `dev` head and are green, and `dev` is added to the push triggers (SEC-04b).
3. Both CodeQL alerts are dismissed with the reasons in §7.
4. SEC-02 and SEC-07 are fixed. Both are small changes.
5. SEC-03, SEC-05, SEC-06, SEC-10 and KM-1 are each either fixed or recorded as a PM risk acceptance with a target date. SEC-05 and SEC-10 should be fixed before the national rollout.

## 11. Follow-up recommendations

- [ ] **Project L3 prod-gate checklist** (proposed file: `security/prod-gate-checklist.md`, to replace the generic financial template for this project). Each item gets a checkbox and a sign-off from the PM (the sole approver; ops and security roles can be added later):
  1. G3 verdict, this audit and its re-audit are APPROVE; 0 open findings with CVSS ≥ 7.0; CodeQL and Trivy green on the release commit.
  2. Secrets in the secret store: JWT key pair, `APP_CRYPTO_KEYS` and active key ID, file-signing key, S3 keys, DB `sms_app` and owner passwords, Redis password, Telegram token and webhook secret (at least 32 characters). Bootstrap-admin password removed after first start. Production keys differ from dev and staging.
  3. Swagger off. `app.telegram.mock.enabled=false`. No `local` or `test` profile active. `secureCookie=true`.
  4. Default-deny NetworkPolicy, including **egress** for the worker. Data stores reachable only from the api, worker and migrate pods. Management port reachable only from monitoring.
  5. DB TLS (`sslmode=verify-full`) and Redis AUTH, or a recorded risk acceptance. `logServerErrorDetail=false`.
  6. TLS certificate valid for more than 30 days. HSTS on in ingress-nginx.
  7. Backups encrypted, restore rehearsed once (TM-011), data kept in Cambodia (ADR-002).
  8. Only synthetic data in non-production environments (TM-012). The production database starts empty apart from reference data.
  9. Nightly jobs scheduled: retention, report refresh and (after SEC-06) audit-chain check, each with an alert.
  10. Rollback plan: previous image digest and Flyway forward-fix plan written down.
  11. PM sign-off with date.
- [ ] Write `security/runbook-key-rotation.md` (JWT every 90 days, column key yearly with re-encryption, file-signing, DB and Telegram keys) and `security/runbook-incident.md` (child-data breach: contain, revoke sessions with `logout-all` and permission-version bump, rotate keys, notify schools and parents).
- [ ] Monthly dependency scan and patch: keep Dependabot PRs merged, and keep the weekly schedules working.
- [ ] External penetration test before the national rollout, focused on access control across schools and districts.
- [ ] Check the audit-log backup and archive every quarter, and build the ADR-005 2-year archive and 5-year deletion before 2028.

---

**security-auditor sign-off**

| Date | Agent / person | Notes |
|------|----------------|-------|
| 2026-12-14 | security-auditor | Automated audit, REJECT (SEC-01) |
| | PM (sole approver) | Human review / risk acceptance for medium items |
