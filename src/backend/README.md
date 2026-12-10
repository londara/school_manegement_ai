# School Management System — Backend

REST API and background worker for the school management system for Cambodian public schools.
Spring Boot 4.2 · Java 25 · Maven · PostgreSQL 18 · Redis

- Design: [architecture-overview](../../docs/design/architecture-overview.md) · API: [API_REQUIREMENTS](../../docs/plans/API_REQUIREMENTS.md) · database: [DATABASE_DESIGN](../../docs/plans/DATABASE_DESIGN.md)
- Decisions: [ADR-001 … ADR-008](../../docs/design/adr/) · progress: [docs/sprints](../../docs/sprints/)

---

## 1. Quick start (developer PC)

```bash
export JAVA_HOME=/path/to/jdk-25          # team PC: C:\Users\ksg-usr\tools\jdk-25 (the java on PATH is 17)
./mvnw verify                              # build + all tests + coverage gates
./mvnw spring-boot:run -Dspring-boot.run.profiles=api,local
```

| What | Where |
|---|---|
| API | `http://localhost:8080/api/v1/...` |
| **API documentation (Swagger UI)** | `http://localhost:8080/swagger-ui.html` — OpenAPI JSON: `/v3/api-docs` (see §3a) |
| Health / metrics (internal port, never public) | `http://localhost:8081/actuator/health`, `/actuator/prometheus` |
| Your DB login | `config/application-local.yml` (git-ignored; never commit it) |
| Local services | PostgreSQL 18 database `sms`, Redis on `localhost:6379` — setup in [src/infra/local/windows/README.md](../infra/local/windows/README.md) (no Docker on the PC) |

On the first start with the `local` profile the app creates a throw-away JWT key (logins end on restart), a
download-link key, and a **column-encryption key in `~/.sms/column-key`** (kept across restarts; deleting it makes
encrypted student fields on your PC unreadable). Uploaded files go to `~/.sms/files`.

---

## 2. Requirements

- **JDK 25.** Maven does not download JDKs; point `JAVA_HOME` at a JDK 25 for every build command.
- **No Docker.** Tests use H2; the optional PostgreSQL tests use a local database (see §4).
- Locally installed **PostgreSQL 18** and **Redis** (team PC: Windows Redis 3.0.504 — enough for counters, locks and
  caches; it has no Streams, which is why jobs use a PostgreSQL queue, ADR-007 A1).

---

## 3. How the code is organised

Modular monolith: one deployable, packages by business area. Each module has `api` (controllers, request records
with validation) and `application` (services: transactions, permission checks, audit). SQL is written with
`JdbcClient` — no entity graphs, every query is visible and indexed for 10,000 schools.

| Module (`kh.sms.*`) | What it does | Main endpoints (`/api/v1`) |
|---|---|---|
| `auth` | Login (Argon2id), lockout, JWT access + rotating refresh cookies, CSRF, sessions, users and roles | `/auth/*`, `/me`, `/users`, `/roles` |
| `org` | Schools, provinces / districts / communes, levels, grades, tracks (cached) | `/schools`, `/provinces`, `/grades`, `/tracks` |
| `academic` | Academic years (exactly one current), semesters, assessment periods, subjects, curriculum per grade / track, mention bands | `/academic-years`, `/subjects`, `/curriculum-subjects`, `/mention-rules` |
| `people` | Staff (assignments with history, optional login), students (temporary `TMP-` IDs, duplicate warning, encrypted sensitive fields), guardians, Excel imports | `/staff`, `/students`, `/guardians`, `/schools/{id}/students/import` |
| `classes` | Classes, enrollments (one ACTIVE per student), move / drop out, teaching assignments, teacher home | `/schools/{id}/classes`, `/classes`, `/enrollments`, `/me/teaching` |
| `jobs` | PostgreSQL job queue + worker, file uploads / downloads (local folder or S3 / SeaweedFS), Excel helpers | `/jobs/{id}`, `/files/uploads`, `/files/{id}` |
| `audit` | Append-only audit log in the same transaction, hash chain | (internal) |
| `shared` | Errors, i18n, security helpers, caching, DB scope, paging, request IDs, rate limiting | — |
| `attendance`, `assessment`, `transfer`, `communication`, `reporting` | Later sprints (packages reserved) | — |

### Request flow

```
browser ── /api/v1/... ──► Next.js (same origin) ──► Spring Boot (api profile)
                                                     │  RequestIdFilter → rate limit → JWT from cookie → CSRF
                                                     │  controller (validation) → service (permission + scope, audit)
                                                     ▼
                                    PostgreSQL (row-level security per transaction)   Redis (cache, counters)
```

### Security model (three layers, ADR-004)

1. **Permission** — `AccessGuard.require("STUDENT_EDIT")` etc.; codes come from the role catalog (seed `V51`).
2. **Scope** — the user's roles give a scope (system / national / province / district / school).
   `AccessGuard.requireSchool(...)` answers **404, never 403**, for records outside the scope (IDs cannot be probed).
   National data (calendar, curriculum) is written only by nationwide roles (`requireNationwide`).
3. **Row-level security in PostgreSQL** — `ScopedJpaTransactionManager` passes the user's scope to PostgreSQL at
   the start of every transaction (`set_config('app.scope', …)`); policies (`V6`, `V66`) hide other schools' rows
   even if a query forgets a filter.

Rules that follow from layer 3 — easy to get wrong:

- **Every database read must run inside a transaction** (`@Transactional`, `TransactionTemplate`). Plain auto-commit
  JDBC has no scope, so PostgreSQL returns nothing. H2 has no RLS, so unit tests do **not** catch this.
- `SystemScope.run(...)` only takes effect when a transaction *begins*. For a narrow cross-school lookup inside a
  user request use `SystemReads.read(...)` (new short read-only transaction) and return the minimum (an ID, a count).
- Background jobs run with system scope; the request that queues a job checks the user's permission and school first.

### Personal data

- **Class S fields** (ethnicity, disability, ID Poor) are stored as one AES-256-GCM value (`ColumnCrypto`, bound to
  the student ID), shown only with `STUDENT_SENSITIVE_VIEW`; every read is audited (`READ_SENSITIVE`); never cached,
  logged or imported.
- Logs never contain personal data (`PiiMask`); phone numbers in audit records are masked.

### Errors (RFC 9457)

Every error is `application/problem+json` with a catalog `code` (`ErrorCode`), a message in the caller's language
(`Accept-Language: km` or `en`; Khmer screens get Khmer digits ០–៩), a `requestId`, and `errors[]` for field
problems (`FieldErrorCode`). Texts live in `src/main/resources/i18n/messages*.properties` — add every new code to
**all three** files (a test checks this). Frontends decide by `code`, never by message text.

### Conventions

- Lists use **keyset paging**: `?cursor=&limit=` → `{items, page: {nextCursor, hasMore}}`; no `COUNT(*)`.
- Updates need the `version` the client saw (optimistic locking → `409 VERSION_CONFLICT`); PATCH changes only the
  fields sent.
- Creates accept an `Idempotency-Key` header (safe retries).
- IDs are strings in JSON responses.
- Every class and public method has a Korean + English Javadoc and a `// req:` line naming the requirement IDs.
- Every change is audited (`AuditService.record`) in the same transaction.

### Background jobs and files (ADR-007, ADR-002)

- Jobs are rows in `jobs`; workers claim them with `FOR UPDATE SKIP LOCKED`, report progress, retry with back-off,
  and recover jobs from dead workers. Users poll `GET /api/v1/jobs/{id}` (only their own jobs).
- A handler that writes data must call `JobContext.recordResult(...)` inside its write transaction and check
  `recordedResult()` first, so a retry never writes twice.
- Uploads (`POST /files/uploads`, `.xlsx` only, ≤ 10 MB) are checked for real xlsx content, macros, zip bombs and
  path tricks; downloads use 15-minute signed links bound to the user.
- Excel import (students, staff): download the template → upload → start the import → poll the job. All rows are
  checked first; **one bad row imports nothing** and produces an error report (the user's rows plus an "Errors"
  column in their language).

### How to write a new background job (step by step)

Use a job for anything that can take longer than a normal request (imports, exports, PDFs, ranking, sending
messages). The user gets `202 Accepted` with a job ID at once and watches the progress.

**1. The handler** — one Spring bean per job type, in the module that owns the work:

```java
@Service
public class ClassExportJob implements JobHandler {

    static final String TYPE = "CLASS_EXPORT";
    public record Payload(long classId) { }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public JobResult run(JobContext context) {
        // (a) A retry after the data was already written: return the earlier result, do not write again
        Map<String, Object> done = context.recordedResult();
        if (done != null) {
            return JobResult.of(done);
        }
        Payload p = context.payload(Payload.class);
        long schoolId = context.schoolId();           // always stay inside the job's school

        // (b) Reads inside a transaction (row-level security needs it) — readOnly TransactionTemplate
        List<Row> rows = readOnly.execute(status -> loadRows(schoolId, p.classId()));
        context.progress(50, "LOADED");               // short text, never personal data

        // (c) Business problem the user must fix → JobFailure (not retried), message from the error catalog
        if (rows.isEmpty()) {
            throw new JobFailure(ErrorCode.NOT_FOUND);
        }

        // (d) Writes in ONE transaction, and record the result inside it
        Map<String, Integer> result = transaction.execute(status -> {
            Map<String, Integer> r = write(rows);
            context.recordResult(r);
            return r;
        });
        return JobResult.of(result);                  // or new JobResult(summary, fileId) for a file
    }
}
```

**2. The request that starts it** — permission and school scope are checked here, because the job itself runs
with system scope:

```java
@Transactional
public Queued start(long classId) {
    long schoolId = classes.schoolOf(classId);
    guard.requireSchool("CLASS_MANAGE", schoolId);   // 404 outside the user's scope
    long jobId = jobs.enqueue(ClassExportJob.TYPE, schoolId, new ClassExportJob.Payload(classId));
    return new Queued(String.valueOf(jobId));         // controller answers 202 Accepted
}
```

**3. The client** polls `GET /api/v1/jobs/{jobId}` → `status` QUEUED / RUNNING / SUCCEEDED / FAILED, `progress`,
`result`, `resultFileId` (download with `GET /files/{id}` → signed link) and `error.message` in the user's language.

**4. What the worker does for you**

| Situation | What happens |
|---|---|
| Handler returns | Job SUCCEEDED, result saved |
| `JobFailure` / `ApiException` thrown | Job FAILED at once with that catalog code (no retry) |
| Any other exception (database down, bug) | Retried with growing waits up to `max-attempts`, then FAILED with `JOB_FAILED` |
| Worker dies mid-job | Another worker picks it up after `stuck-after` (heartbeat via `progress`) |

**5. Rules to remember**

- Never read with plain JDBC outside a transaction in a handler (PostgreSQL would return nothing).
- Never write in more than one transaction without `recordResult` — a retry would write twice.
- Keep payloads small (IDs, a file ID), never personal data.
- Test it: `@SpringBootTest`, queue through the API, then `worker.runPending()` and check `GET /api/v1/jobs/{id}`
  (see `ImportIntegrationTest`).
- Locally the API process runs jobs too (`local` profile); on servers only the `worker` pods do.

---

## 3a. API documentation — Swagger UI (OpenAPI 3)

The API documents itself with **springdoc-openapi** (`OpenApiConfig`): every endpoint, request and response record,
and validation rule, grouped by area (01 Authentication … 13 Files).

| | |
|---|---|
| Swagger UI | `http://localhost:8080/swagger-ui.html` |
| OpenAPI JSON (for Postman, client generators) | `http://localhost:8080/v3/api-docs` |
| Switched on | `local` profile only (`springdoc.api-docs.enabled`, `springdoc.swagger-ui.enabled`) |
| Switched off | Default, tests, **production** — the paths answer `404` |

**Trying requests ("Try it out"):**

1. Open the **01 Authentication** group → `GET /api/v1/auth/csrf` → *Execute* (sets the `XSRF-TOKEN` cookie).
2. `POST /api/v1/auth/login` with `{"username": "...", "password": "..."}` → *Execute*. The browser now holds the
   HttpOnly session cookie and sends it with every request.
3. Call any endpoint. Swagger UI copies the `XSRF-TOKEN` cookie into the `X-XSRF-TOKEN` header for POST / PUT /
   PATCH / DELETE by itself. Set `Accept-Language` to `en` or `km` to choose the language of error messages.
4. A user that must change the password first gets `PASSWORD_CHANGE_REQUIRED` — change it with
   `POST /api/v1/auth/change-password` (or in the web app) and log in again.

Non-browser clients can send `Authorization: Bearer <access token>` instead (no CSRF token needed).

**Security:** the document lists every endpoint of a system holding children's data, so it stays **off in
production**. On a dev / staging server it may be switched on with `SPRINGDOC_API_DOCS_ENABLED=true` and
`SPRINGDOC_SWAGGER_UI_ENABLED=true`; the ingress only routes `/api`, so it is reachable only through
`kubectl port-forward`. The data behind it still needs a login and the user's permissions.

**When you add endpoints** nothing extra is needed: controllers and request records are picked up automatically.
Give a new controller a `@Tag(name = "NN Area", description = "...")` so it appears in the right group.

---

## 4. Tests

```bash
./mvnw verify      # compile, tests, JaCoCo gates (lines ≥ 80 %, branches ≥ 70 %)
./mvnw test        # tests only
./mvnw test -Dtest='StudentApiIntegrationTest'   # one class
```

| Tests | Database | When they run |
|---|---|---|
| Unit + integration (default) | H2 in-memory (`application-test.yml`, schema `src/test/resources/db/h2`) | Always |
| `@Tag("postgres")` (9 tests: migrations, constraints, row-level security) | Local PostgreSQL test database **`sms_test`** | Only when `SMS_TEST_PG_URL`, `SMS_TEST_PG_USER`, `SMS_TEST_PG_PASSWORD` are set; otherwise skipped. CI always runs them |

The PostgreSQL tests **wipe** their database, so they refuse any database whose name does not end in `_test`.
Create it once (superuser): `CREATE DATABASE sms_test ENCODING 'UTF8' TEMPLATE template0`, then:

```bat
set SMS_TEST_PG_URL=jdbc:postgresql://localhost:5432/sms_test
set SMS_TEST_PG_USER=postgres
set SMS_TEST_PG_PASSWORD=your-local-password
mvnw.cmd verify
```

- Integration tests use `@SpringBootTest` + MockMvc and `src/test/java/kh/sms/support/TestAccounts` (users with
  roles, schools, login cookies).
- Background jobs do not run by themselves in tests (`app.jobs.enabled=false`); call `JobWorker.runPending()`.
- Coverage report: `target/site/jacoco/index.html`.

---

## 5. Database migrations

| Path | Contents |
|---|---|
| `src/main/resources/db/migration` | Flyway migrations for PostgreSQL (`V1`…, next free number: see the highest file) |
| `src/main/resources/db/seed` | Seed data used by PostgreSQL and H2 (`V50` reference data, `V51` roles and permissions) |
| `src/test/resources/db/h2` | H2 copy of each schema migration (same file name; H2 has no partial / GIN indexes and no RLS) |

Rules (checked in CI by `.github/scripts/check-migrations.sh`):

- A new migration uses the **next number above the highest one** (never fill a gap).
- Every H2 copy has a PostgreSQL original with the same name; mirror schema changes in `db/h2`.
- Never edit an applied migration — add a new one.
- Avoid the H2 reserved words `month`, `value`, `key` as column names.

On servers, migrations run once per release in a Helm pre-install / pre-upgrade Job (`migrate` profile, owner
role). The api and worker pods run with Flyway off and only the `sms_app` password (ADR-008 #8).

---

## 6. Profiles and configuration

| Profile | Use |
|---|---|
| `api` (default) | HTTP API process |
| `worker` | Background job process (runs the job worker) |
| `migrate` | Runs Flyway and exits with code 0 (Helm Job) |
| `local` | Developer PC: readable logs, full tracing, generated keys, jobs also run in the API process |
| `test` | Tests on H2, in-memory cache instead of Redis |

Settings come from environment variables (secrets never in files, ADR-004):

| Variable | Meaning |
|---|---|
| `DB_URL`, `DB_USER`, `DB_PASSWORD`, `DB_POOL_SIZE` | App connection (role `sms_app`, subject to row-level security) |
| `DB_MIGRATION_URL`, `DB_OWNER_USER`, `DB_OWNER_PASSWORD` | Migration connection (owner role; migrate Job only) |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | Redis |
| `APP_SECURITY_JWT_PRIVATE_KEY`, `APP_SECURITY_JWT_PUBLIC_KEY` | Token signing keys (EC P-256, PEM) |
| `APP_CRYPTO_KEYS`, `APP_CRYPTO_ACTIVE_KEY_ID` | Column-encryption keys `1:<Base64 32 bytes>[,2:…]` and the active one |
| `APP_FILES_STORE`, `APP_FILES_S3_ENDPOINT`, `APP_FILES_S3_BUCKET`, `APP_FILES_S3_ACCESS_KEY`, `APP_FILES_S3_SECRET_KEY`, `APP_FILES_SIGNING_KEY` | File storage (LOCAL or S3 / SeaweedFS) and the download-link key |
| `APP_BOOTSTRAP_ADMIN_USERNAME`, `APP_BOOTSTRAP_ADMIN_PASSWORD` | First super admin, created once if none exists |
| `SERVER_PORT`, `MANAGEMENT_PORT`, `TRACING_SAMPLING`, `ERROR_TYPE_BASE` | Ports, tracing, error type URL |

---

## 7. Adding a feature — checklist

1. Migration `Vnn__*.sql` (+ H2 copy), with indexes for the queries you will write and RLS policies for
   school-owned tables.
2. Service in `<module>/application`: permission + scope check first, `@Transactional`, audit every change,
   `version` on updates.
3. Controller in `<module>/api` with validated request records; errors as `ApiException(ErrorCode…)`.
4. New error codes in `ErrorCode` + the three `messages*.properties`.
5. Integration test (MockMvc + `TestAccounts`): happy path, validation, 404 outside scope, 403 without permission.
6. Think about PostgreSQL: does every read run in a transaction? Does RLS let the user see what the code reads?
7. Dates: "today" is `SchoolTime.today(clock)`, never `LocalDate.now()` — the server is in UTC
   (RA-3-01; `SchoolTimeRuleTest` fails the build).
8. No slow work inside a database transaction: password hashing, network calls, virus scan, file storage,
   Excel parsing. Read in a short transaction, do the slow part outside, write in another short one
   (`TransactionTemplate`; see `LoginService`, `FileService.upload`) (RA-3-02).
9. Security counters (lockout, rate limits, attempts) change in **one SQL statement**, never read-then-write
   (see `AccountRepository.recordFailure`). Load scripts must fail when they did no work (RA-3-07).
10. **Every new query on a large table has its index** (scores, attendance, audit, results, enrollments): name
    the query next to the index in the migration (`-- the class ranking list`), or write why none is needed.
    For a new hot path, check `EXPLAIN` on PostgreSQL with realistic data (S4-T09 found two missing ones)
    (RA-4-01). Indexes on big partitioned tables after go-live: `ON ONLY` + `CONCURRENTLY` per partition +
    `ATTACH` (RA-4-02).
11. Times the code writes and later compares come from `DbTime` (microseconds, what the database stores)
    (RA-4-05). Parent / student data: the family RLS rules (V73) only allow reads of their own rows — still
    check the guardian link in the service, and answer `404` for anything not theirs or not published.
12. **Every "check, then write" across statements names its lock or uses a conditional write** (RA-5-04): either
    the write itself carries the check (`update … where status = 'PENDING'`, `where published_at is null`,
    `insert … on conflict do nothing`, a unique constraint) or the code takes a row / advisory lock first and the
    comment next to it says which lock and in which order (e.g. "class row, then student rows"). Two locks are
    always taken in the order written there. Sprint 5 found two races of this kind only in review.
13. Messages to other people (Telegram, in-app) are never written in a user's request: queue a job in the same
    transaction; the job (system scope) writes `notifications` rows; the sender sends them (ADR-010).
14. **IDs from `integer` / `smallint` columns** (districts, provinces, academic years, periods, semesters, grades,
    tracks) are read as `Integer` / `Short`, or the SQL casts them (`cast(d.id as bigint)`) before
    `getObject(i, Long.class)` (RA-6-02). H2 converts silently; PostgreSQL fails at run time, so only the
    PostgreSQL tests in CI catch it. Every job a PostgreSQL API test queues is checked `SUCCEEDED` (RA-6-01).
15. `./mvnw verify` green; update the sprint log.

---

## 8. Build and deploy

- Image: `Dockerfile` (layered Spring Boot jar on Temurin 25 JRE, non-root user 10001). One image runs as api,
  worker or migrate (profile).
- CI (`.github/workflows/ci.yml`): build, H2 + PostgreSQL 18 tests, coverage gates, end-to-end tests with
  synthetic data. Deploy: Helm chart `src/infra/helm/school-sms` (ADR-008).
- Grafana dashboard: `src/infra/grafana/dashboards/backend-overview.json`.
