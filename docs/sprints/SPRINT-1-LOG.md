# Sprint 1 Log — Foundation, Login, Schools

> **Sprint**: 1 (weeks 5–6) · **Plan**: [sprint-1-tasks.md](../design/sprint-1-tasks.md)
> **Tracking**: flow project *Daily Work* (1037205) — Part A–D tasks
> **Status**: ✅ **CLOSED — Sprint gate approved by PM (2026-12-03)** with self-evaluation 87 / 100.
> Carried over to Sprint 2 (explicit, PM-accepted): first CI run on GitHub + branch protection (T04),
> dev deploy when the cluster exists (T17), first E2E run in CI (T19), k6 load test, retro actions RA-1-01…06.

---

## Part D — CI, deploy, synthetic data, QA (2026-12-03)

| Task | Status | Evidence |
|---|---|---|
| S1-T04 CI | ✅ Written · ⏳ not yet run | `.github/workflows/ci.yml` (backend + PostgreSQL 18 service + JaCoCo gate, frontend + Vitest gate, testdata, helm, e2e), `security.yml` (gitleaks history, Trivy, SBOM, dependency review), `codeql.yml`, `dependabot.yml`. All Actions pinned to commit SHAs. `git init` done (branch `main`, **no commit, no remote** — PM decides) + gitleaks pre-commit hook installed (v8.18.0, checksum verified); full scan of the 322 trackable files: **no leaks** (one false positive in a Javadoc line reworded) |
| S1-T17 Helm + deploy | ✅ Written · ⏳ no cluster | `src/infra/helm/school-sms` (web / api / worker, HPA, PDB, NetworkPolicies, ingress `/api` → api, read-only root FS, non-root, no SA token, secrets from an existing Secret), `values-dev.yaml`, Dockerfiles (backend layered jar, web standalone), `deploy.yml` (build → Trivy → push with SBOM + provenance → `helm upgrade` when `DEV_KUBECONFIG` exists). ADR-008 (ACCEPTED, PM 2026-12-03) |
| S1-T18 Synthetic data | ✅ Done | `src/infra/testdata`: Khmer names, `SYN-` EMIS codes, `syn.` usernames, `000` phones; opt-in guard + refuses `*prod*` databases; 7 tests pass; 10 schools → 240 users; 10,000 schools → 220,275 users in 0.7 s. Generated Argon2id hash **verified by the backend's Spring encoder** (right password true, wrong false) |
| S1-T19 Sprint QA | ✅ Done · ⏳ E2E in CI | Playwright: setup (super admin first login, CSV import, school, 2 directors) + 4 login scenarios × desktop Chrome + Android (Pixel 7) = 9 tests, listed OK; run in CI only (PM decision). Re-verification below. Self-evaluation below |

### Verification (re-run 2026-12-03)

| Check | Result |
|---|---|
| Backend `mvnw verify` (JDK 25) | 112 run · 0 failures · 7 skipped (PostgreSQL — run in CI) · **93.7 % lines / 75.8 % branches** |
| Frontend lint / typecheck / Vitest | 0 problems · **49 passed** · **80.1 % lines / 70.4 % branches** (gate now enforced in `vitest.config.mts`) |
| Frontend build | `output: standalone`; 16 routes; standalone `server.js` smoke run: pages, static chunks, `/api` proxy, backend readiness probe all OK |
| Synthetic data | 7 / 7 tests; hash compatible with the backend |
| Playwright | 9 tests discovered; not executed locally (CI only) |
| gitleaks | 0 findings |
| Not run locally | actionlint (download blocked by the permission system), `helm lint` (no Helm on the PC) — both run in CI; GitHub validates workflow syntax on push |

### 7-dimension self-evaluation (Skill 04 §6)

| Dimension | Weight | Score | Why not higher |
|---|---|---|---|
| Completeness | 20 % | 80 | All 19 tasks implemented, but three DoDs need outside steps: CI checks have not run on GitHub (T04), merge-to-main deploy needs the dev cluster (T17), E2E runs only in CI (T19) |
| Traceability | 15 % | 95 | `// req:` on code, ADR-001…008, sprint log, flow tasks |
| Security | 20 % | 85 | Strong base (Argon2id, CSRF, RLS, CSP, non-root images, pinned Actions, 0 leaks). Open: CodeQL / Trivy never run yet; CSP needs `'unsafe-inline'` for scripts; api pods hold the migration password (ADR-008 follow-up); local Redis without password (RISK-021) |
| Performance | 10 % | 75 | Keyset paging, trigram index, Redis cache, HPA; **no load test yet** (k6 on the 10,000-school staging set is planned) |
| Readability | 15 % | 90 | Korean + English Javadoc on backend, READMEs, ADRs; frontend comments English only |
| Standards | 10 % | 95 | ADR-008 written for the Part D decisions (improvement loop 1); directory rules kept |
| Test coverage | 10 % | 90 | Both gates met; PostgreSQL and E2E tests only in CI |
| **Weighted total** | | **87** | Loop 1 raised Standards 85 → 95 (total 86 → 87). Further loops cannot move the score without the outside steps below → **PM escalation** (Skill 04 §1 [E]) |

### Escalation to PM — what raises the score to ≥ 90

| # | Needs | Closes |
|---|---|---|
| 1 | Create the GitHub repository, first commit and push (you choose the repo; I do not push) | T04 DoD, CodeQL / Trivy first run, E2E run (Completeness, Security, Test coverage) |
| 2 | Turn on branch protection requiring `backend`, `frontend`, `testdata`, `helm`, `e2e` | "PR checks block on failure" |
| 3 | Dev cluster in the data center + `dev` environment secret `DEV_KUBECONFIG` | T17 DoD (merge → dev) |
| 4 | Load test with k6 on staging (planned) | Performance |

---

## Part C — Frontend (2026-12-03)

| Task | Status | Evidence |
|---|---|---|
| S1-T02 Frontend skeleton | ✅ Done | `src/frontend`: Next.js 16.5.0 (Cache Components, Partial Prefetching), React 19.3, Tailwind 4.3, shadcn/ui (Radix, nova preset), Kantumruy Pro font (Khmer + Latin), light / dark / system theme, next-intl with `km.json` / `en.json` (155 keys each, same keys), TanStack Query, `/api/*` rewritten to the backend on the same origin, security headers (CSP, `frame-ancestors 'none'`, nosniff, DENY) |
| S1-T14 Login + layout | ✅ Done | Login, forced first-login password change, role-based sidebar from `menuFor(me)` (later screens show "Sprint N" and open a placeholder), language switch (saved to the profile), Khmer digits ០–៩ on Khmer screens, errors shown from the server's localized `detail` + `code` + request ID, session-over codes → login page, `next` redirect limited to same-site paths |
| S1-T15 Admin screens | ✅ Done | Schools (list with search / province / district / status filters and keyset "load more", create, details; edit with `version` for super admin, view-only otherwise), users (list, create with one-time temporary password, edit with `version`, add / remove role with matching scope picker, reset password, unlock, log out everywhere), roles & permissions, location CSV import, my profile + my devices |

### Verification

| Check | Result |
|---|---|
| `pnpm lint` / `pnpm typecheck` | 0 problems |
| `pnpm test` (Vitest + Testing Library) | **49 passed** (8 files): Khmer digits, API client (CSRF, refresh-and-retry, Problem Details), menus, login form, app shell, school form (PATCH only changed fields + version, levels, conflict), paging hooks, temporary-password dialog |
| Coverage (lib, hooks, components) | **80.1 % lines, 70.4 % branches** (TEST-PLAN: components / hooks ≥ 70 % lines) |
| `pnpm build` | 16 routes, all prerendered (static or partial) |
| Real run (backend jar on JDK 25 + `pnpm start`) | All pages 200; security headers present; through the `/api` proxy: CSRF token, wrong login → `INVALID_CREDENTIALS` (English), no CSRF → `CSRF_INVALID`, anonymous `/me` → `UNAUTHENTICATED` (Khmer) |

### Decisions and deviations in Part C

| Item | Decision | Reason |
|---|---|---|
| Rendering | Logged-in pages are client components; data comes from `/api/v1/me` etc. through TanStack Query | Cache Components forbids reading cookies outside `<Suspense>`; keeps pages static and cacheable at the edge (1M users) |
| Language | Stored per device (`localStorage`) and in the profile; server render is always Khmer | Khmer first (NFR-USE-01); no hydration mismatch |
| Idempotency | New `Idempotency-Key` per create attempt | Same key on a corrected resubmit would get `IDEMPOTENCY_KEY_REUSED` |
| `use-mobile` hook | Rewritten with `useSyncExternalStore` | shadcn's version fails the React 19 `set-state-in-effect` lint rule |
| Khmer texts | First draft | Needs review by a native speaker (EXT-011) before the pilot |
| Full login in the real run | Not tested | Needs a real account in the local `sms` database (bootstrap admin env vars) — left to the PM |

---

## Part B — Login and security (2026-12-03)

| Task | Status | Evidence |
|---|---|---|
| S1-T08 Auth | ✅ Done | Login (username), Argon2id, lockout 5 / 15 min (also for unknown usernames, same answer), ES256 JWT 15 min + rotating refresh cookie 30 d with reuse detection, CSRF double-submit, logout / logout-all / my devices, first-login password change enforced, `/me` (roles, permissions). 14 integration tests |
| S1-T09 Authorization + RLS | ✅ Done | Permission → scope → **PostgreSQL row-level security** (`V61`, schools). Scope passed per transaction with `set_config(..., true)` (PgBouncer-safe). Outside scope → 404. RLS test runs on `sms_test`; scope values unit-tested |
| S1-T10 Users & roles API | ✅ Done | API-USR-01..09, API-REF-04..06: create with temporary password, scope must match role, no role above own rank, own-school only for directors, reset / unlock / force logout, role permissions editable (not SUPER_ADMIN). 13 integration tests |
| S1-T11 Schools & reference API | ✅ Done | API-SCH-01..05, API-LOC-01..04, API-REF-01..03: super admin only edits schools (AMB-010), optimistic locking, EMIS duplicates, keyset paging, Redis cache for reference data, gazetteer CSV import (all-or-nothing). 7 integration tests |
| S1-T12 Audit service | ✅ Done | Same-transaction (MANDATORY), append-only, per-school daily **hash chain** + verifier (tamper detected in test), canonical JSON, phone masked in audit data |
| S1-T13 Rate limit + idempotency | ✅ Done | Fixed-window limiter on Redis (login 5/min per username + 20/min per IP, users 300/min, parents 60/min); `Idempotency-Key` replay / in-progress / reused-key handling. Redis down → in-memory fallback |

### Verification

| Check | Result |
|---|---|
| `./mvnw verify` | **112 run · 105 passed · 0 failed · 7 skipped** (PostgreSQL tests on `sms_test`, run when `SMS_TEST_PG_*` is set) |
| Coverage | **93.7 % lines, 75.8 % branches** (gates 80 / 70 met) |
| Real run on local PostgreSQL 18 + Windows Redis 3.0.504 | V61 applied; health UP (db + redis); CSRF token, wrong-login (generic 401), no-CSRF (`CSRF_INVALID`), anonymous `/me` (`UNAUTHENTICATED`) all correct; Lua rate-limit script works on Redis 3.0 |

### Decisions and deviations in Part B

| Item | Decision | Reason |
|---|---|---|
| Rate limiter | Own fixed-window limiter (INCR + PEXPIRE Lua) instead of Bucket4j (ADR-006 #11) | Works on Redis 3.0.504 (local) and Redis 8; no extra library |
| Lockout counter | Stored in the `users` row (authoritative); Redis only for unknown usernames | Survives Redis outages (NFR-AVAIL-04) |
| Login by phone | Not yet (username only) | Phone numbers are not unique; revisit with guardians (Sprint 2) |
| SELF roles (parent / student) | Only nationwide admins assign them for now | Directors manage parents through the guardian flow (Sprint 2 / 5) |
| JWT keys | From secret store; app refuses to start without them, except `local` / `test` (generated key) | ADR-004 §2.3 |
| First super admin | Created once from `APP_BOOTSTRAP_ADMIN_USERNAME` / `_PASSWORD` when none exists | No default passwords in code |
| New error codes | `ROLE_ALREADY_ASSIGNED`, `IDEMPOTENCY_KEY_REUSED` (+ A.5 `USERNAME_TAKEN`, `DUPLICATE_CODE`, `CANNOT_DISABLE_SELF`) | Added to API Appendix A first (98 codes) |
| **Error fixed:** migration numbering | RLS migration renamed V6 → **V61**; new migrations always take the next number above the highest applied | Flyway rejects lower numbers on existing databases (flow comment on Part B) |
| Telegram password reset (FR-AUTH-006) | Sprint 6, as planned | Needs the Telegram module |

---

## Part A — Backend foundation (2026-12-03)

| Task | Status | Evidence |
|---|---|---|
| S1-T01 Backend skeleton | ✅ Done | `src/backend`: Spring Boot 4.2.0, Java 25, **Maven** (wrapper), 13 module packages, api / worker / local profiles, virtual threads. `./mvnw verify` → BUILD SUCCESS |
| S1-T03 Local stack | ✅ Done | **This PC has no Docker (PM).** Local setup = installed PostgreSQL 18 (database `sms`); login in untracked `src/backend/config/application-local.yml`. Backend started with `api,local`: health / liveness / readiness UP, Prometheus metrics served, RFC 9457 errors OK. No Docker / docker compose (removed, PM). Redis: Windows Redis 3.0.504 on 6379, health UP (PM decision) |
| S1-T05 Flyway baseline | ✅ Done | `db/migration` V1–V5 + V60 grants, `db/seed` V50–V51. **All 8 migrations applied on real PostgreSQL 18 in 0.99 s.** Seed + scope rules verified on H2 (6 tests). 6 PostgreSQL tests (append-only grants, partitions, scope errors) run on the local `sms_test` database when `SMS_TEST_PG_*` is set |
| S1-T06 H2 schema | ✅ Done | `src/test/resources/db/h2` V1–V5, used by all H2 tests. **Drift check removed** (needed Docker; PM 2026-12-03) — migrations and `db/h2` are kept in step by code review |
| S1-T07 Errors / i18n / logging | ✅ Done | RFC 9457 problem details, catalog A.2–A.4 + A.14 in Khmer (០–៩) and English, request ID filter, structured ECS logs, PII masking. 33 tests |
| S1-T16 Observability | ✅ Done | Actuator health probes + Prometheus on internal port 8081 only, OTLP tracing (endpoint by env), Grafana dashboard. 4 tests |

### Test results (`./mvnw verify`, JDK 25)

| Item | Result |
|---|---|
| Tests | 55 run · 49 passed · 0 failed · 6 skipped (PostgreSQL tests: run when `sms_test` env vars are set) |
| Line coverage | **95.8 %** (target ≥ 80 %) |
| Branch coverage | **82.9 %** (target ≥ 70 %) |
| Coverage gate | All checks met |

### Changes and decisions during Part A

| Change | Reason | Recorded in |
|---|---|---|
| Build tool **Maven** instead of Gradle | PM request | ADR-001, DEV-PLAN §2, memory |
| JDK 25 installed in the team tools folder | Maven cannot download JDKs; machine had Java 17 / 21 only | backend README |
| PostgreSQL **18.7** (not 19.0) | 19.0 is a brand-new major release; take the first patch release later | ADR-001 follow-up |
| `roles.rank` renamed `role_rank` | Avoid SQL keyword clash in H2 | V4 / H2 V4 |
| OTLP metrics / log push turned off | Metrics via Prometheus scrape, logs via stdout → Loki | application.yml |
| **Problem:** MinIO has no Docker images any more | Object storage replacement needed before Sprint 2 | flow comment on Part A; ADR-002 update pending |

### Open items

1. **No Docker (PM decision):** Docker, Testcontainers, docker compose and the drift check are removed. The 6 PostgreSQL tests now run against a local test database **`sms_test`** (create it once, set `SMS_TEST_PG_*` env vars — backend README). They skip until then.
   - Local note: the app currently logs in as the `postgres` superuser, so V60 (least-privilege grants for `sms_app`) is skipped locally — acceptable on a developer PC only; CI and servers use `sms_owner` / `sms_app`.
2. **Redis:** PM decision — local development uses the **Windows Redis 3.0.504** on 6379 (backend health: redis UP). Enough for Part B; no Streams / ACL → job-queue decision before Sprint 2 (RISK-021). ⚠️ It has no password and listens on all interfaces — PM to set `bind 127.0.0.1` + `requirepass`.
3. Choose the MinIO replacement (SeaweedFS or Garage) and update ADR-002 — before Sprint 2.
4. Install the gitleaks pre-commit hook (`hooks/pre-commit-gitleaks.sh`) once the repository is under git.
