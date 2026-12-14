# API Requirements: School Management System (Cambodian Public Schools)

| | |
|---|---|
| **Version** | 0.2 (draft for review): added error message catalog, [Appendix A](#appendix-a-error-message-catalog) |
| **Based on** | [PROPOSAL.md](PROPOSAL.md), [DATABASE_DESIGN.md](DATABASE_DESIGN.md) |
| **Backend** | Spring Boot 4 (Java 25) · PostgreSQL · Redis |
| **Frontend (main client)** | Next.js · Telegram bot |
| **Target scale** | 10,000+ schools · ~7M user accounts · up to ~1M users online at the same time |
| **Status** | Requirements only. No code has been written yet. |

> Items marked ⚠️ depend on the open questions in [DATABASE_DESIGN.md §10](DATABASE_DESIGN.md#10-questions-to-confirm-with-a-school--moeys-️).
> **Phase** column: **1** = first release, **2** = AI phase, **L** = later.

---

## 1. Purpose and Scope

This document defines **what the REST API must provide**: the endpoints, the rules every endpoint must follow, and the performance, caching and security requirements. It is the contract between the backend (`src/backend`) and the frontend (`src/frontend`) and the Telegram bot.

Each endpoint has an ID (e.g. `API-ATT-02`) so it can be traced to requirements, code and tests.

**Main clients**

| Client | Users | Notes |
|---|---|---|
| Next.js web app | All roles | Works on phone and computer |
| Telegram bot | Parents (main), teachers (alerts) | Calls the same API through a bot service |
| Background workers | System | Ranking, PDF, Telegram sending, imports, nightly summaries |

---

## 2. General Conventions

| Topic | Rule |
|---|---|
| Base URL | `https://<host>/api/v1` |
| Versioning | Version in the path (`/v1`). Breaking changes → `/v2`; old version kept for at least 6 months |
| Format | JSON, UTF-8 (Khmer text must round-trip exactly) |
| Field names | `camelCase` in JSON (`nameKh`, `academicYearId`); `snake_case` stays in the database |
| URL names | Plural nouns, kebab-case: `/assessment-periods`, `/teaching-assignments` |
| IDs | Numeric IDs are sent as **strings** in JSON (`"id": "1234567"`) so large `bigint` values are safe in JavaScript |
| Dates | `YYYY-MM-DD` (school dates, Asia/Phnom_Penh) |
| Timestamps | ISO-8601 in UTC: `2026-12-03T00:15:00Z` |
| Language | `Accept-Language: km` (default) or `en`. Error messages and reference names are returned in that language |
| Empty values | Omitted fields are not changed on `PATCH`; `null` clears a field |
| Enums | UPPER_SNAKE strings, the same as the database (`ABSENT_NO_PERMISSION`) |
| Request tracing | Every response has `X-Request-Id`. The client may send its own; otherwise the server creates one. It is written to every log line |

### 2.1 HTTP Methods

| Method | Use |
|---|---|
| `GET` | Read. Never changes data |
| `POST` | Create, or start an action (`/publish`, `/lock`, `/calculate`) |
| `PUT` | Replace a whole set (e.g. the full attendance sheet of a session) |
| `PATCH` | Change some fields of one record |
| `DELETE` | Delete or deactivate. History records (enrollments, scores after lock, results) are never hard-deleted |

### 2.2 Success Responses

Single record:

```json
{ "id": "1024", "nameKh": "សុខ ដារា", "gender": "F", "version": 3 }
```

List (always paginated, see §5):

```json
{
  "items": [ { "id": "1024", "nameKh": "សុខ ដារា" } ],
  "page": { "limit": 50, "nextCursor": "eyJpZCI6MTA3NH0", "hasMore": true }
}
```

### 2.3 Error Responses

All errors use **RFC 9457 Problem Details** with an extra `code` field that the frontend can rely on:

```json
{
  "type": "https://<host>/errors/score-out-of-range",
  "title": "Score is out of range",
  "status": 422,
  "code": "SCORE_OUT_OF_RANGE",
  "detail": "Score for Mathematics must be between 0 and 50.",
  "requestId": "c0a8012e-7f3b-4d1e",
  "errors": [
    { "field": "scores[3].score", "code": "MAX_EXCEEDED", "message": "ពិន្ទុលើសពី 50" }
  ]
}
```

| Status | When | Example `code` |
|---|---|---|
| 400 | Badly formed request | `INVALID_REQUEST` |
| 401 | Not logged in / token expired / wrong login | `UNAUTHENTICATED`, `TOKEN_EXPIRED`, `INVALID_CREDENTIALS` |
| 403 | Logged in but not allowed | `FORBIDDEN`, `NOT_ASSIGNED_TO_CLASS`, `PASSWORD_CHANGE_REQUIRED` |
| 404 | Not found **or not visible to this user** (do not reveal that it exists) | `NOT_FOUND` |
| 409 | Conflict with current state | `VERSION_CONFLICT`, `PERIOD_LOCKED`, `ALREADY_ENROLLED`, `DUPLICATE_CODE` |
| 422 | Business rule failed | `SCORE_OUT_OF_RANGE`, `SUBJECT_NOT_IN_CURRICULUM` |
| 423 | Account locked | `ACCOUNT_LOCKED` |
| 429 | Too many requests | `RATE_LIMITED` (with `Retry-After`) |
| 503 | Overloaded / maintenance | `SERVICE_UNAVAILABLE` (with `Retry-After`) |

**Rules**
- Never return stack traces, SQL, or internal class names.
- Login errors are always generic: "wrong username or password".
- Every `code`, with its Khmer and English message and what the frontend should do, is listed in **[Appendix A: Error Message Catalog](#appendix-a-error-message-catalog)**. A new error code must be added there before it is used in code.

---

## 3. Authentication and Sessions

| Item | Requirement |
|---|---|
| Access token | JWT, valid **15 minutes**, signed (RS256 / ES256). Contains `userId`, roles and scopes (school / district / province), and permission version |
| Refresh token | Random value, valid **30 days**. Stored **only as a hash** in `user_sessions`. **Rotated on every refresh**; reuse of an old refresh token revokes the whole session (theft detection) |
| Web (Next.js) | Tokens in `HttpOnly`, `Secure`, `SameSite=Lax` cookies. Never in `localStorage`. State-changing requests need a CSRF token |
| Telegram bot / server-to-server | `Authorization: Bearer <token>` |
| Passwords | BCrypt or Argon2. Minimum 8 characters. Never logged, never sent by Telegram or email |
| Lockout | 5 wrong passwords → locked 15 minutes (`users.locked_until`). Counted in Redis and in the database |
| First login | `mustChangePassword = true` → every endpoint except change-password returns `403 PASSWORD_CHANGE_REQUIRED` |
| Logout everywhere | Revokes all `user_sessions` of the user and bumps the permission version so old access tokens are rejected |
| Stateless | No server memory sessions. Any backend server can handle any request (needed for horizontal scaling) |

---

## 4. Authorization (Roles, Scopes, Permissions)

Every request is checked in **three layers**:

1. **Permission:** does the user's role have the permission? (`role_permissions`, cached in Redis)
2. **Scope:** is the target record inside the user's school / district / province? A parent may see **only their own children**; a student **only themself**.
3. **Database row-level security:** a second safety layer. The API sets the user's scope with `SET LOCAL` at the start of each transaction (works with PgBouncer in transaction mode).

Records outside the user's scope return **404**, not 403, so IDs cannot be probed.

### 4.1 Permission Codes (initial list)

| Code | Meaning | Default roles |
|---|---|---|
| `SYSTEM_ADMIN` | Manage reference data, roles, permissions | SUPER_ADMIN |
| `SCHOOL_MANAGE` | Create / edit schools | SUPER_ADMIN only (PM decision 2026-12-03: provincial officers view only) |
| `USER_MANAGE` | Create users, assign roles, reset passwords | SUPER_ADMIN, SCHOOL_DIRECTOR, SCHOOL_ADMIN (own school) |
| `STAFF_MANAGE` | Staff records and school assignments | SCHOOL_DIRECTOR, SCHOOL_ADMIN |
| `STUDENT_VIEW` | View student records | School roles, officers (read-only) |
| `STUDENT_EDIT` | Create / edit students and guardians | SCHOOL_DIRECTOR, SCHOOL_ADMIN |
| `STUDENT_SENSITIVE_VIEW` | See ethnicity, disability, ID Poor details | SCHOOL_DIRECTOR, SCHOOL_ADMIN, officers (summaries) |
| `CALENDAR_MANAGE` | Academic years, semesters, assessment periods | SUPER_ADMIN, SCHOOL_DIRECTOR |
| `CURRICULUM_MANAGE` | Subjects, curriculum rules, mention rules | SUPER_ADMIN, MINISTRY_OFFICER |
| `CLASS_MANAGE` | Classes, enrollments, teaching assignments, promotion | SCHOOL_DIRECTOR, SCHOOL_ADMIN |
| `ATTENDANCE_TAKE` | Take attendance for **assigned** classes | TEACHER, SCHOOL_ADMIN |
| `ATTENDANCE_VIEW` | View attendance | School roles, officers |
| `SCORE_ENTER` | Enter scores for **assigned** class + subject | TEACHER |
| `SCORE_APPROVE` | Lock periods, calculate and publish results | SCHOOL_DIRECTOR |
| `RESULT_VIEW` | View results and rankings | School roles, officers |
| `TRANSFER_MANAGE` | Request / accept transfers | SCHOOL_DIRECTOR, SCHOOL_ADMIN |
| `ANNOUNCEMENT_MANAGE` | Create announcements | SCHOOL_DIRECTOR, SCHOOL_ADMIN, officers |
| `REPORT_VIEW_SCHOOL` / `_DISTRICT` / `_PROVINCE` / `_NATIONAL` | Dashboards and statistics at each level | Matching role |
| `AUDIT_VIEW` | Read audit logs | SUPER_ADMIN, SCHOOL_DIRECTOR (own school) |

Teachers get extra checks: `ATTENDANCE_TAKE` and `SCORE_ENTER` apply **only** to classes and subjects in their `teaching_assignments` (homeroom teacher: whole class).

---

## 5. Lists, Pagination, Filtering, Sorting

| Rule | Requirement |
|---|---|
| Pagination | **Keyset (cursor) pagination** on every list: `?limit=50&cursor=<opaque>`. `OFFSET` paging is **not allowed** (slow on large tables) |
| Page size | Default 50, maximum 200 |
| Total count | Not returned by default (`COUNT(*)` is slow at scale). Ask with `?includeTotal=true` only on small, scoped lists (e.g. one class) |
| Filtering | Query parameters: `?status=ACTIVE&gradeId=7` |
| Sorting | `?sort=nameKh` or `?sort=-createdAt` (minus = descending). Only fields that have an index are allowed |
| Name search | `?q=ដារា` (minimum 2 characters; uses trigram index; always inside one school unless the user is an officer) |
| Required scope | Large lists **must** include a scope (school, class or district). Requests without one return `400 SCOPE_REQUIRED` |
| Academic year | Endpoints on partitioned data (attendance, scores, results) always resolve an `academicYearId` (from the class or the request) so only one partition is read |

---

## 6. Performance, Caching and Scaling Requirements

### 6.1 Response-Time Targets (measured at the server, 95th percentile)

| Type of endpoint | p95 target | p99 target |
|---|---|---|
| Cached reads (reference data, published results, report book) | **≤ 50 ms** | ≤ 150 ms |
| Normal reads (class list, attendance sheet, score sheet) | **≤ 200 ms** | ≤ 500 ms |
| Writes (save attendance, save scores) | **≤ 300 ms** | ≤ 800 ms |
| Search | ≤ 300 ms | ≤ 800 ms |
| Heavy work (ranking, PDF, import, export) | Returns `202 Accepted` in ≤ 200 ms; done in the background | — |

### 6.2 Load Targets (must pass a load test before national launch)

| Scenario | Target |
|---|---|
| Report-book week | **1,000,000 parents online**, ~35,000 requests/s, error rate < 0.1% |
| Morning attendance (7:00–8:00) | **100,000 teachers** saving attendance within the hour |
| Month-end score entry | 100,000 teachers entering scores; ranking for 10,000 schools finishes in ≤ 2 hours |

### 6.3 Redis Caching Rules

| Data | Endpoint IDs | Cached? | TTL | Cleared when |
|---|---|---|---|---|
| Locations, levels, grades, tracks, roles | `API-LOC-*`, `API-REF-*` | ✅ | 24 h | Admin changes them |
| Subjects, curriculum rules, mention rules | `API-CUR-*` | ✅ | 24 h | Admin changes them |
| User permissions and scopes | (used by every request) | ✅ | 15 min | Role or permission changes |
| Class list of a school, teaching assignments | `API-CLS-01`, `API-CLS-10` | ✅ | 1 h | Class / assignment changes |
| Published results and report books | `API-RES-05`, `API-RES-06`, `API-PAR-*` | ✅ | Until changed | Results re-published |
| Dashboards and district / province summaries | `API-RPT-*` | ✅ | Until nightly refresh | Nightly job |
| Attendance and scores **while being entered** | `API-ATT-*`, `API-SCO-*` | ❌ | — | Always from the database |
| Sensitive student fields | — | ❌ | — | Never cached in shared caches |

**Cache rules**
- Cache keys always include scope and language: `result:v1:{enrollmentId}:{period}:{lang}`.
- When data changes, the **cache is deleted after the database commit** (not before).
- Protection against many requests rebuilding the same key at once (single-flight lock).
- If Redis is down, the API still works from the database (slower, but no errors).

### 6.4 HTTP Caching Headers

| Data | Header |
|---|---|
| Public reference data | `Cache-Control: public, max-age=3600` + `ETag` (can be cached by CDN) |
| Personal data (report book, my children) | `Cache-Control: private, no-cache` + `ETag` → client gets `304 Not Modified` if unchanged |
| Sensitive data (student details, audit) | `Cache-Control: no-store` |

### 6.5 Rate Limits (Redis counters)

| Who / what | Limit |
|---|---|
| Login | 5 per minute per username + 20 per minute per IP |
| OTP request (password reset, Telegram link) | 3 per 15 minutes per user / phone |
| Normal logged-in user | 300 requests per minute |
| Parent | 60 requests per minute |
| Export / PDF / import | 5 per minute per user |
| Telegram bot service | Separate higher limit (service account) |

Responses include `X-RateLimit-Limit`, `X-RateLimit-Remaining`; `429` includes `Retry-After`.

### 6.6 Scaling Rules for Every Endpoint

1. **No server state** in memory between requests (sessions, uploads in progress, locks → Redis).
2. **No N+1 queries.** Lists load related data in batches.
3. **Reads that can be slightly old** (reports, dashboards, history) go to the **read replica**.
4. **Timeouts:** database 5 s, Redis 200 ms, external (Telegram, AI) 10 s. Circuit breakers on external calls.
5. **Anything slower than ~1 s becomes a background job** (§7).

---

## 7. Background Jobs (Async Pattern)

Heavy work returns at once and runs in a worker:

```
POST /api/v1/classes/77/results/calculate      → 202 Accepted
                                                  Location: /api/v1/jobs/9f3c...
                                                  { "jobId": "9f3c...", "status": "QUEUED" }

GET  /api/v1/jobs/9f3c...                       → { "status": "RUNNING", "progress": 60 }
GET  /api/v1/jobs/9f3c...                       → { "status": "DONE", "resultUrl": "/api/v1/files/..." }
```

| Status | Meaning |
|---|---|
| `QUEUED` → `RUNNING` → `DONE` | Normal |
| `FAILED` | `error` contains a Problem Details object |

Used by: result calculation, report book PDFs, Excel import, exports, year-end promotion, Telegram broadcasts, national exam import.

## 8. Safe Writes: Idempotency and Concurrency

| Rule | Requirement |
|---|---|
| Idempotency | All `POST` endpoints that create or start something accept `Idempotency-Key: <uuid>`. The same key within 1 h (was 24 h; ADR-007 amended for review N-09) returns the first result instead of doing it twice (stored in Redis). Needed for weak mobile internet and retries |
| Optimistic locking | Editable records return `version`. Updates send `If-Match: "<version>"` or `version` in the body. If someone else changed it first → `409 VERSION_CONFLICT` |
| Bulk saves | Attendance and score sheets are saved as **one transaction per sheet**: all rows succeed or none |
| Audit | Every create / update / delete of students, enrollments, scores, results, roles and transfers writes an `audit_logs` row with before and after values |

---

## 9. Endpoints

Columns: **ID** · **Method** · **Path** · **Permission** · **Description** · **Phase**.
All paths are under `/api/v1`.

### 9.1 Authentication (`API-AUTH`)

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-AUTH-01 | POST | `/auth/login` | Public | Username (or phone) + password → tokens. Applies lockout and writes `login_history` | 1 |
| API-AUTH-02 | POST | `/auth/refresh` | Refresh token | New access token; rotates refresh token | 1 |
| API-AUTH-03 | POST | `/auth/logout` | Logged in | Revokes the current session | 1 |
| API-AUTH-04 | POST | `/auth/logout-all` | Logged in | Revokes all sessions of the user | 1 |
| API-AUTH-05 | POST | `/auth/change-password` | Logged in | Old + new password; clears `mustChangePassword` | 1 |
| API-AUTH-06 | POST | `/auth/password-reset/request` | Public | Sends a 6-digit code by Telegram (no SMS). Always returns `202` (does not reveal if the account exists). Users without Telegram ask their school admin for a new temporary password (`API-USR-07`) | 1 |
| API-AUTH-07 | POST | `/auth/password-reset/confirm` | Public | Code + new password. Max 5 attempts, code valid 10 min, used once | 1 |
| API-AUTH-08 | GET | `/me` | Logged in | Current user, roles, scopes, permissions, preferred language | 1 |
| API-AUTH-09 | PATCH | `/me` | Logged in | Change display name, phone, preferred language | 1 |
| API-AUTH-10 | GET | `/me/sessions` | Logged in | My devices (from `user_sessions`) | 1 |
| API-AUTH-11 | DELETE | `/me/sessions/{sessionId}` | Logged in | Log out one device | 1 |
| API-AUTH-12 | GET | `/me/login-history` | Logged in | My recent logins (last 90 days) | L |

### 9.2 Locations (`API-LOC`) — cached, read-only

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-LOC-01 | GET | `/provinces` | Logged in | All provinces | 1 |
| API-LOC-02 | GET | `/provinces/{id}/districts` | Logged in | Districts of a province | 1 |
| API-LOC-03 | GET | `/districts/{id}/communes` | Logged in | Communes of a district | 1 |
| API-LOC-04 | POST | `/locations/import` | `SYSTEM_ADMIN` | Import gazetteer file (job) | 1 |

### 9.3 Reference Data (`API-REF`) — cached

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-REF-01 | GET | `/education-levels` | Logged in | 3 levels | 1 |
| API-REF-02 | GET | `/grades` | Logged in | Grades 1–12 | 1 |
| API-REF-03 | GET | `/tracks` | Logged in | Science / Social science ⚠️ | 1 |
| API-REF-04 | GET | `/roles` | `USER_MANAGE` | Roles and their default scope type | 1 |
| API-REF-05 | GET | `/permissions` | `SYSTEM_ADMIN` | All permission codes | 1 |
| API-REF-06 | PUT | `/roles/{roleId}/permissions` | `SYSTEM_ADMIN` | Replace a role's permissions (clears permission cache) | 1 |

### 9.4 Schools (`API-SCH`)

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-SCH-01 | GET | `/schools` | Officers, `SCHOOL_MANAGE` | Schools in my scope. Filters: `provinceId`, `districtId`, `levelId`, `q`, `isActive` | 1 |
| API-SCH-02 | GET | `/schools/{schoolId}` | In scope | School details with levels | 1 |
| API-SCH-03 | POST | `/schools` | `SCHOOL_MANAGE` | Create school (unique `emisCode`) | 1 |
| API-SCH-04 | PATCH | `/schools/{schoolId}` | `SCHOOL_MANAGE` | Edit school | 1 |
| API-SCH-05 | PUT | `/schools/{schoolId}/levels` | `SCHOOL_MANAGE` | Set which levels the school teaches | 1 |
| API-SCH-06 | POST | `/schools/import` | `SCHOOL_MANAGE` | Bulk import schools from Excel (job) | 1 |

### 9.5 Users and Roles (`API-USR`)

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-USR-01 | GET | `/users` | `USER_MANAGE` | Users in my scope. Filters: `schoolId`, `roleCode`, `q`, `isActive` | 1 |
| API-USR-02 | GET | `/users/{userId}` | `USER_MANAGE` | User details with roles | 1 |
| API-USR-03 | POST | `/users` | `USER_MANAGE` | Create user with a temporary password (`mustChangePassword = true`) | 1 |
| API-USR-04 | PATCH | `/users/{userId}` | `USER_MANAGE` | Edit; activate / deactivate | 1 |
| API-USR-05 | POST | `/users/{userId}/roles` | `USER_MANAGE` | Give a role with a scope. **The scope must match the role** (e.g. TEACHER requires `schoolId`); users cannot give roles above their own | 1 |
| API-USR-06 | DELETE | `/users/{userId}/roles/{userRoleId}` | `USER_MANAGE` | Remove a role | 1 |
| API-USR-07 | POST | `/users/{userId}/reset-password` | `USER_MANAGE` | New temporary password; revokes all sessions | 1 |
| API-USR-08 | POST | `/users/{userId}/unlock` | `USER_MANAGE` | Clear lockout | 1 |
| API-USR-09 | POST | `/users/{userId}/logout-all` | `USER_MANAGE` | Force logout (e.g. lost phone) | 1 |

### 9.6 Staff (`API-STF`)

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-STF-01 | GET | `/schools/{schoolId}/staff` | `STAFF_MANAGE` or `STUDENT_VIEW` | Current staff of a school (`end_date IS NULL`). Filters: `position`, `q` | 1 |
| API-STF-02 | GET | `/staff/{staffId}` | In scope | Staff details and work history | 1 |
| API-STF-03 | POST | `/staff` | `STAFF_MANAGE` | Create staff (unique `staffCode`); optionally create a login | 1 |
| API-STF-04 | PATCH | `/staff/{staffId}` | `STAFF_MANAGE` | Edit staff | 1 |
| API-STF-05 | POST | `/schools/{schoolId}/staff-assignments` | `STAFF_MANAGE` | Assign staff to school with position and start date | 1 |
| API-STF-06 | POST | `/staff-assignments/{id}/end` | `STAFF_MANAGE` | End assignment (transfer / retire) | 1 |
| API-STF-07 | POST | `/schools/{schoolId}/staff/import` | `STAFF_MANAGE` | Import staff from Excel (job) | 1 |

### 9.7 Students and Guardians (`API-STU`)

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-STU-01 | GET | `/schools/{schoolId}/students` | `STUDENT_VIEW` | Students with an active enrollment in the school. Filters: `gradeId`, `classId`, `gender`, `q` | 1 |
| API-STU-02 | GET | `/students/lookup?studentCode=` | `TRANSFER_MANAGE` | Find a student by code across schools (for transfers; returns minimal fields only) | 1 |
| API-STU-03 | GET | `/students/{studentId}` | `STUDENT_VIEW` | Student details. Sensitive fields only with `STUDENT_SENSITIVE_VIEW`; `hasLogin` tells whether the student has a login (S7-T10) | 1 |
| API-STU-04 | POST | `/students` | `STUDENT_EDIT` | Create student. Server warns about possible duplicates (same name + date of birth) before creating | 1 |
| API-STU-05 | PATCH | `/students/{studentId}` | `STUDENT_EDIT` | Edit student (`version` required) | 1 |
| API-STU-06 | GET | `/students/{studentId}/guardians` | `STUDENT_VIEW` | Guardians of a student | 1 |
| API-STU-07 | POST | `/students/{studentId}/guardians` | `STUDENT_EDIT` | Link an existing or new guardian (relationship, `isPrimary`) | 1 |
| API-STU-08 | DELETE | `/students/{studentId}/guardians/{guardianId}` | `STUDENT_EDIT` | Unlink guardian | 1 |
| API-STU-09 | PATCH | `/guardians/{guardianId}` | `STUDENT_EDIT` | Edit guardian | 1 |
| API-STU-10 | POST | `/guardians/{guardianId}/account` | `STUDENT_EDIT` | Create a parent login and a Telegram link code | 1 |
| API-STU-10a | POST | `/guardians/{guardianId}/telegram-link-code[?replace=true]` | `STUDENT_EDIT` | An 8-digit Telegram link code for the guardian's login, for a printed slip (10 min). `409 TELEGRAM_ALREADY_LINKED` when the parent already uses Telegram, unless `replace=true` (the UI asks first) | 1 |
| API-STU-10b | POST | `/guardians/{guardianId}/account/password-reset`, `/students/{studentId}/account/password-reset` | `STUDENT_EDIT` | A new temporary password for the parent's or student's login (shown once, `no-store`); the old one stops working and all sessions end. Temporary passwords work **72 h** (`app.security.password.temporary-ttl`); a login after that answers `401 TEMP_PASSWORD_EXPIRED`, told only after the right password (RA-5-06, S7-T03) | 1 |
| API-STU-11 | GET | `/students/{studentId}/history` · family: `/me/children/{studentId}/history` | `STUDENT_VIEW` (the student's **current** school) · family of the child | Timeline Grade 1 → 12: `years` (prior years and enrollments in one list, oldest first, each with `source` PRIOR / ENROLLMENT, school, class, status, result, average), `transfers` (waiting / accepted; not for families), `nationalExams`, `certificates`. Another school reaches it only after an accepted transfer (read with system scope after the check, ADR-011 #8) | 1 |
| API-STU-12 | POST | `/schools/{schoolId}/students/import` | `STUDENT_EDIT` | Import students + guardians + enrollments from Excel (job). Returns a row-by-row error report | 1 |
| API-STU-13 | GET | `/students/import-template` | `STUDENT_EDIT` | Download the Excel template | 1 |
| API-STU-14 | POST | `/students/{studentId}/photo` | `STUDENT_EDIT` | Upload photo (max 2 MB, JPEG/PNG; stored in object storage) | L |

### 9.8 Academic Calendar (`API-CAL`)

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-CAL-01 | GET | `/academic-years` | Logged in | All years; `?current=true` for the current one (cached) | 1 |
| API-CAL-02 | POST | `/academic-years` | `CALENDAR_MANAGE` | Create year ⚠️ | 1 |
| API-CAL-03 | POST | `/academic-years/{id}/set-current` | `SYSTEM_ADMIN` | Make it the only current year | 1 |
| API-CAL-04 | GET / POST | `/academic-years/{id}/semesters` | Read: logged in · Write: `CALENDAR_MANAGE` | Semesters 1 and 2 | 1 |
| API-CAL-05 | GET / POST | `/academic-years/{id}/assessment-periods` (GET: optional `?schoolId=` → `locked` is that school's lock, AMB-002) | Read: logged in · Write: `CALENDAR_MANAGE` | Monthly tests and semester exams ⚠️ | 1 |
| API-CAL-06 | POST | `/schools/{schoolId}/assessment-periods/{id}/lock` | `SCORE_APPROVE` (that school) | Lock the period **for the school** (AMB-002): its scores can no longer change | 1 |
| API-CAL-07 | POST | `/schools/{schoolId}/assessment-periods/{id}/unlock` | `SCORE_APPROVE` (that school) | Unlock for the school with a required reason (audited) | 1 |
| API-CAL-08 | GET / PUT | `/school-days`, `/school-days/week` | Read: logged in · Write: `SYSTEM_ADMIN` (nationwide) | School week (ISO days, default Monday–Saturday, PM 2026-12-07) and all holidays (cached) | 1 |
| API-CAL-09 | POST / DELETE | `/holidays`, `/holidays/{id}` | `CALENDAR_MANAGE` (nationwide) | National public holidays: no attendance, not counted in monthly totals | 1 |

> ⚠️ If locking is per school rather than national, lock/unlock becomes `/schools/{schoolId}/assessment-periods/{id}/lock`. To confirm.

### 9.9 Curriculum (`API-CUR`) — cached

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-CUR-01 | GET | `/subjects` | Logged in | Subject list | 1 |
| API-CUR-02 | POST / PATCH | `/subjects`, `/subjects/{id}` | `CURRICULUM_MANAGE` | Create / edit subject | 1 |
| API-CUR-03 | GET | `/curriculum-subjects?academicYearId=&gradeId=&trackId=` | Logged in | Subjects of a grade with max score and coefficient | 1 |
| API-CUR-04 | PUT | `/curriculum-subjects?academicYearId=&gradeId=&trackId=` | `CURRICULUM_MANAGE` | Replace the subject list of a grade ⚠️ | 1 |
| API-CUR-05 | POST | `/curriculum-subjects/copy` | `CURRICULUM_MANAGE` | Copy all rules from one year to the next | 1 |
| API-CUR-06 | GET / PUT | `/mention-rules?academicYearId=&levelId=` | Read: logged in · Write: `CURRICULUM_MANAGE` | Mention bands. Server checks bands cover 0–100 without overlap ⚠️ | 1 |

### 9.10 Classes, Enrollments, Teaching Assignments (`API-CLS`)

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-CLS-01 | GET | `/schools/{schoolId}/classes?academicYearId=` | `STUDENT_VIEW` | Classes of a school for a year (cached) | 1 |
| API-CLS-02 | GET | `/classes/{classId}` | In scope | Class details, homeroom teacher, counts | 1 |
| API-CLS-03 | POST | `/schools/{schoolId}/classes` | `CLASS_MANAGE` | Create class (unique name per school per year) | 1 |
| API-CLS-04 | PATCH | `/classes/{classId}` | `CLASS_MANAGE` | Edit class, change homeroom teacher | 1 |
| API-CLS-05 | GET | `/classes/{classId}/students` | In scope | Active students of the class, sorted by name (one query, no N+1) | 1 |
| API-CLS-06 | POST | `/classes/{classId}/enrollments` | `CLASS_MANAGE` | Enroll one or many students. Rejects a student already ACTIVE elsewhere (`409 ALREADY_ENROLLED`) | 1 |
| API-CLS-07 | PATCH | `/enrollments/{enrollmentId}` | `CLASS_MANAGE` | Change status: `DROPPED_OUT` (reason required), `COMPLETED`, repeater flag | 1 |
| API-CLS-08 | POST | `/enrollments/{enrollmentId}/move` | `CLASS_MANAGE` | Move to another class in the same school and year | 1 |
| API-CLS-09 | POST | `/schools/{schoolId}/promotion` | `CLASS_MANAGE` | Year-end: set `yearResult` and create next-year enrollments (job, preview first with `?dryRun=true`) | 1 |
| API-CLS-10 | GET | `/classes/{classId}/teaching-assignments` | In scope | Who teaches each subject (cached) | 1 |
| API-CLS-11 | PUT | `/classes/{classId}/teaching-assignments` | `CLASS_MANAGE` | Set teachers for all subjects of a class | 1 |
| API-CLS-12 | GET | `/me/teaching` | Teacher | **Teacher home:** my classes and subjects for the current year | 1 |

### 9.11 Attendance (`API-ATT`) — not cached while being entered

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-ATT-01 | GET | `/classes/{classId}/attendance?date=` | `ATTENDANCE_TAKE` / `ATTENDANCE_VIEW` | Attendance sheet: every active student with status (`PRESENT` if no record). Says if attendance was already taken that day (one attendance per class per day, BR-020) | 1 |
| API-ATT-02 | PUT | `/classes/{classId}/attendance?date=` | `ATTENDANCE_TAKE` (assigned class) | Save the sheet: creates / updates the session and **replaces** the absent / late list in one transaction. Idempotent. Teachers: today and up to 3 days back; director: any date in the academic year (AMB-001) | 1 |
| API-ATT-03 | GET | `/schools/{schoolId}/attendance/daily?date=` | `ATTENDANCE_VIEW` | Director: which classes have / have not taken attendance, absence counts | 1 |
| API-ATT-04 | GET | `/students/{studentId}/attendance?from=&to=` | `ATTENDANCE_VIEW`, parent (own child) | A student's absences and lates in a date range (max 1 school year) | 1 |
| API-ATT-05 | GET | `/classes/{classId}/attendance/summary?month=` | `ATTENDANCE_VIEW` | Monthly totals per student (for the report book) | 1 |

**Save request (API-ATT-02)**

```json
PUT /api/v1/classes/77/attendance?date=2026-12-03
Idempotency-Key: 4b1d0c8e-...

{
  "version": 2,
  "absences": [
    { "enrollmentId": "9001", "status": "ABSENT_PERMISSION", "note": "ឈឺ" },
    { "enrollmentId": "9007", "status": "LATE" }
  ]
}
```

Rules: students not in `absences` are present · every `enrollmentId` must be ACTIVE in the class on that date · parents of absent students are notified through the queue (not inside the request).

### 9.12 Scores (`API-SCO`) — not cached while being entered

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-SCO-01 | GET | `/classes/{classId}/scores?assessmentPeriodId=&subjectId=` | `SCORE_ENTER` (assigned) / `RESULT_VIEW` | Score sheet for one subject: every student, current score, max score, locked flag | 1 |
| API-SCO-02 | PUT | `/classes/{classId}/scores?assessmentPeriodId=&subjectId=` | `SCORE_ENTER` (assigned subject) | Save the whole sheet in one transaction | 1 |
| API-SCO-03 | GET | `/classes/{classId}/scores/overview?assessmentPeriodId=` | `RESULT_VIEW` | All subjects × students: which subjects are complete | 1 |
| API-SCO-03b | GET | `/schools/{schoolId}/scores/overview?assessmentPeriodId=` | `RESULT_VIEW` | Every class of the school: active students, curriculum subjects, complete subjects (one query; S4-T07 director screen) | 1 |
| API-SCO-04 | GET | `/students/{studentId}/scores?academicYearId=` | `RESULT_VIEW` | All scores of a student for a year | 1 |
| API-SCO-05 | POST | `/classes/{classId}/scores/import` | `SCORE_ENTER` | Import a score sheet from Excel (validated the same way as API-SCO-02). Body `{fileId, assessmentPeriodId, subjectId}` → 202 `{jobId}` (job `SCORE_IMPORT`; result `{rows, scores, absent}`; all or nothing with a row error report). Rows with no score and no X keep the current value; students not in the file keep theirs | 1 |
| API-SCO-05b | GET | `/classes/{classId}/scores/import-template?assessmentPeriodId=&subjectId=` | as API-SCO-01 | The template of one sheet: the students with their current score / X for absent (round-trips), help with max and decimals | 1 |

**Save request (API-SCO-02)**

```json
PUT /api/v1/classes/77/scores?assessmentPeriodId=31&subjectId=4
Idempotency-Key: 7aa2...

{
  "scores": [
    { "enrollmentId": "9001", "score": 42.5 },
    { "enrollmentId": "9002", "isAbsent": true },
    { "enrollmentId": "9003", "score": 50 }
  ]
}
```

**Validation (server side, all required):**
- Score between 0 and `maxScore` for the class's grade and track (`422 SCORE_OUT_OF_RANGE`)
- Subject is in the class's curriculum (`422 SUBJECT_NOT_IN_CURRICULUM`)
- Period belongs to the class's academic year
- Period not locked (`409 PERIOD_LOCKED`)
- Teacher is assigned to this class + subject (`403`)
- Each enrollment is in the class; `isAbsent = true` means `score` must be empty

### 9.13 Results and Rankings (`API-RES`)

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-RES-01 | POST | `/classes/{classId}/results/calculate` | `SCORE_APPROVE` | Calculate averages, ranks, mentions for a period / semester / year (job). Body: `resultType`, `assessmentPeriodId` or `semesterId` | 1 |
| API-RES-02 | POST | `/schools/{schoolId}/results/calculate` | `SCORE_APPROVE` | Same for all classes of a school (job, one Redis lock per school) | 1 |
| API-RES-03 | GET | `/classes/{classId}/results?resultType=&assessmentPeriodId=&semesterId=` | `RESULT_VIEW` | Class ranking list (rank / class size, mention) | 1 |
| API-RES-04 | POST | `/classes/{classId}/results/publish` | `SCORE_APPROVE` | Publish results: parents can see them; fills the Redis cache; queues Telegram messages | 1 |
| API-RES-05 | GET | `/students/{studentId}/results?academicYearId=` | `RESULT_VIEW`, parent (own child, **published only**) | A student's results for a year (cached once published) | 1 |
| API-RES-06 | GET | `/students/{studentId}/report-book?academicYearId=&resultType=&assessmentPeriodId=` | Same as above | Report book data: scores per subject, average, rank, mention, absences, teacher comment (cached) | 1 |
| API-RES-07 | PATCH | `/student-results/{resultId}/comment` | Homeroom teacher | Teacher comment (before publishing) | 1 |
| API-RES-08 | POST | `/classes/{classId}/report-books/pdf` | `RESULT_VIEW` | PDF report books for the whole class (job) | 1 |
| API-RES-09 | GET | `/students/{studentId}/report-book/pdf?...` | Same as API-RES-06 | PDF for one student (generated once, then cached in object storage) | 1 |

**Decided:** ties get the same rank and the next rank is skipped (1, 2, 2, 4) (BR-036); semester = (monthly average + semester exam) ÷ 2, year = (S1 + S2) ÷ 2 (BR-035). Both are settings.

### 9.14 National Exams (`API-NEX`)

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-NEX-01 | POST · PUT | `/schools/{schoolId}/national-exams` (one result) · `/national-exams/{id}` `{…, version}` · `/schools/{schoolId}/national-exams/import` `{fileId, academicYearId, examType}` (job) · GET `/national-exams/import-template` | `STUDENT_EDIT` of the school the exam was sat from (BR-041: entered or imported **by the school** from the official published results; was `SYSTEM_ADMIN`) | Matched to the student **by student code at this school only**; an unmatched code is reported (`STUDENT_CODE_NOT_FOUND`), never guessed. One result per student, year and exam (`409 NATIONAL_EXAM_EXISTS`); grade A–F, `passed` defaults to "not F"; subject grades `{code: grade}`. Import: row-by-row errors, nothing on any error, a result on record is replaced. Columns provisional until the official list sample (S7 §4) | 1 |
| API-NEX-02 | GET | `/students/{studentId}/national-exams` | `RESULT_VIEW` (student's current school) · the student's family | A student's national exam results, also those sat from an earlier school (read with system scope after the check) | 1 |
| API-NEX-03 | GET | `/schools/{schoolId}/national-exams?academicYearId=&examType=` | `RESULT_VIEW` | School list with `sat`, `passed`, `female`; students who moved on stay on it | 1 |

### 9.15 Transfers, Certificates, Prior Education (`API-TRF`)

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-TRF-01 | POST | `/transfers` · `GET /transfers/schools?q=` | `TRANSFER_MANAGE` (sending school) | Request a transfer: ends the old enrollment (`TRANSFERRED_OUT`, or `COMPLETED` for `LEVEL_CHANGE` after grade 6 / 9), status `REQUESTED`; `TO_OUTSIDE` is final at once. One waiting transfer per student (`409 TRANSFER_PENDING`). The school search returns name, EMIS code, district and province of any active school (at most 20) | 1 |
| API-TRF-02 | GET | `/schools/{schoolId}/transfers?direction=incoming|outgoing&status=&studentCode=` · `/transfers/{id}` | `TRANSFER_MANAGE` | Students waiting to join / leaving, newest first; find by student code. **Summary only** before accepting (PM 2026-12-10, ADR-011): name, code, gender, date of birth, grade, schools, letter number; the detail adds the yearly history (year, grade, school, result) — no scores, attendance, guardians or contact data | 1 |
| API-TRF-03 | POST | `/transfers/{id}/accept` `{version, classId, enrolledOn?, repeater?}` | `TRANSFER_MANAGE` (receiving school) | Accept and enroll in one of its classes (one transaction: new enrollment on the same student, current school moves). `409 TRANSFER_NOT_PENDING` when already decided; `409 ALREADY_ENROLLED` | 1 |
| API-TRF-04 | POST | `/transfers/{id}/reject` `{version, reason}` · `/cancel` `{version}` | `TRANSFER_MANAGE` | Reject (receiving school, reason required) / cancel (sending school); the enrollment the request ended becomes `ACTIVE` again | 1 |
| API-TRF-05 | GET / POST · PUT `/{certificateId}` | `/students/{studentId}/certificates` | Read: `STUDENT_VIEW` · Write: `STUDENT_EDIT` (current school) | Certificates and diplomas: type, year (in the system or `YYYY-YYYY` before it), issuing school, number, issue date (not in the future); edit with `version`; audited | 1 |
| API-TRF-06 | GET | `/certificates/verify?type=&number=` | Logged in (later: public with rate limit) | Check a certificate number is real | L |
| API-TRF-07 | GET / POST · PUT `/{recordId}` | `/students/{studentId}/prior-education` | Read: `STUDENT_VIEW` · Write: `STUDENT_EDIT` (current school) | Years before the system / outside it: year `YYYY-(YYYY+1)` not in the future, grade, school in the system or its name, result, average 0–100. One per year and grade (`409 PRIOR_YEAR_EXISTS`); edit with `version`; audited | 1 |
| API-TRF-08 | POST · GET template | `/schools/{schoolId}/prior-education/import` `{fileId}` · `/prior-education/import-template` | `STUDENT_EDIT` | Import past years from Excel (job, 202): student matched by code **at this school only** (`STUDENT_CODE_NOT_FOUND`); row-by-row error report, nothing imported on any error; a year and grade on record is replaced, so a file can run twice (`result: {added, replaced}`); school column: EMIS code or name | 1 |

### 9.16 Scholarships (`API-SCL`)

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-SCL-01 | GET / POST | `/scholarships` | Read: logged in · Write: `SYSTEM_ADMIN` | Scholarship programs | L |
| API-SCL-02 | GET / POST | `/students/{studentId}/scholarships` | Read: `STUDENT_SENSITIVE_VIEW` · Write: `STUDENT_EDIT` | Scholarships of a student | L |

### 9.17 Announcements and Notifications (`API-COM`)

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-COM-01 | GET | `/announcements` | Logged in | Announcements for me (my school / class / audience), newest first | 1 |
| API-COM-02 | POST | `/announcements` | `ANNOUNCEMENT_MANAGE` | Create; scope limited to own school / district / province. Optional Telegram send (queued) | 1 |
| API-COM-03 | PATCH / DELETE | `/announcements/{id}` | Creator or `ANNOUNCEMENT_MANAGE` | Edit / remove (remove also cancels its Telegram messages not sent yet) | 1 |
| API-COM-04 | GET | `/me/notifications` | Logged in | My in-app notifications | 1 |
| API-COM-05 | POST | `/me/notifications/read` | Logged in | Mark as read (list of IDs, `all`, or `announcements: true` = announcements seen, sent when the list opens) | 1 |
| API-COM-06 | POST | `/me/telegram/link-code` | Logged in | Create an 8-digit code to link Telegram (valid 10 min; 10 codes / hour). Sending it from another chat moves the link and tells the old chat | 1 |
| API-COM-07 | DELETE | `/me/telegram` | Logged in | Unlink Telegram | 1 |
| API-COM-08 | POST | `/integrations/telegram/webhook` | Telegram secret header | Telegram bot updates (link code, `/attendance`, `/results` commands). Must answer fast (≤ 1 s) and process in the queue | 1 |

**Telegram sending requirements**
- All messages go through a queue; never sent inside a user request.
- Respect Telegram's rate limits (about 30 messages/second per bot); priority order: absence alerts > results ready > announcements.
- Failed messages are retried with back-off; status kept in `notifications`.

### 9.18 Parent and Student Self-Service (`API-PAR`) — cached, high traffic

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-PAR-01 | GET | `/me/children` | Parent | My children with current school and class | 1 |
| API-PAR-02 | GET | `/me/children/{studentId}/summary` | Parent (own child) | One-screen summary: this month's absences, latest published result, announcements | 1 |
| API-PAR-03 | GET | `/me/children/{studentId}/attendance?month=` | Parent (own child) | Attendance for a month | 1 |
| API-PAR-04 | GET | `/me/children/{studentId}/report-book?...` | Parent (own child) | Same data as API-RES-06, **published only** | 1 |
| API-PAR-05 | GET | `/me/student` | Student | My own summary, timetable (L), results, attendance | 1 |

> These endpoints carry most of the load in report-book week. They must be served from Redis after publishing (target p95 ≤ 50 ms).

### 9.19 Reports and Dashboards (`API-RPT`) — from summary tables + read replica

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-RPT-01 | GET | `/schools/{schoolId}/dashboard` | `REPORT_VIEW_SCHOOL` | Nightly: students by grade / gender (all summary counts) with `dataAsOf`. **Live** (PM 2026-12-10, kept ~1 min): `today` (attendance rate of classes that took it, absent, late, classes missing attendance) and `scores` (this month's test: classes complete / all) with `todayAsOf` | 1 |
| API-RPT-02 | GET | `/districts/{districtId}/dashboard?academicYearId=` | `REPORT_VIEW_DISTRICT` (district or its province in scope; 404 outside) | Summary per school, area totals, `dataAsOf` (nightly summary) | 1 |
| API-RPT-03 | GET | `/provinces/{provinceId}/dashboard?academicYearId=` | `REPORT_VIEW_PROVINCE` (in scope; 404 outside) | Summary per district, `dataAsOf` | 1 |
| API-RPT-04 | GET | `/national/dashboard?academicYearId=` | `REPORT_VIEW_NATIONAL` (nationwide) | Summary per province, `dataAsOf` | 1 |
| API-RPT-05 | GET | `/reports/enrollment?scope=&id=&academicYearId=&cursor=&limit=` (scope: SCHOOL / DISTRICT / PROVINCE / NATIONAL) | Matching `REPORT_VIEW_*` | Total / female students, repeaters, dropouts, ID Poor, disability, transfers in / out, classes — per school and grade (DB design §6), a page of schools at a time (keyset on the school), each with `dataAsOf`. A transferred-out student is counted only at the receiving school (BR-061) | 1 |
| API-RPT-06 | POST | `/reports/{reportCode}/export` `{format: XLSX\|PDF, scope, id, academicYearId?}` (`reportCode`: `enrollment` / `dropouts`) | Matching `REPORT_VIEW_*` (checked like API-RPT-05; 404 outside the scope) | Excel / PDF export as a job (202 `{jobId}`; follow at `/jobs/{jobId}`, download the requester's own file). Per school and grade with a total row per school and for the area, year, "data as of". PDF for at most 300 schools, else `REPORT_TOO_LARGE_FOR_PDF` (use Excel). **Plain layout (S7-T08) until the district office form samples arrive** ⚠️ EXT-010 | 1 |
| API-RPT-07 | GET | `/reports/dropouts?scope=&id=&academicYearId=&cursor=&limit=` | Matching `REPORT_VIEW_*` | Where students leave: schools and grades with dropouts (total / female), same paging as API-RPT-05. "When" (by month) later | 1 (where) · L (when) |
| API-RPT-08 | POST | `/reports/refresh` `{academicYearId?}` | `SYSTEM_ADMIN` (nationwide) | Queue the summary refresh now (202, job); the nightly one is queued at 01:00 Cambodia time, once a night over all processes | 1 |

Data is refreshed **nightly**; each response includes `dataAsOf` (timestamp of the last refresh).

### 9.20 Audit (`API-AUD`)

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-AUD-01 | GET | `/audit-logs?tableName=&recordId=` | `AUDIT_VIEW` | History of one record ("who changed this score?"), newest first, cursor pages. A director sees only their own school's records; records without a school only nationwide roles. Phones and e-mail addresses in the old / new values masked, secrets and sensitive values `[hidden]` | 1 |
| API-AUD-02 | GET | `/audit-logs?userId=&from=&to=` | `AUDIT_VIEW` | What one user changed: `from` / `to` are Cambodian dates, both required, at most 31 days (`422 VALIDATION_FAILED` on `to`; `to` before `from`: `INVALID_DATE_RANGE`). Same scope and masking as API-AUD-01 | 1 |

### 9.21 Jobs and Files (`API-JOB`)

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-JOB-01 | GET | `/jobs/{jobId}` | Job owner | Job status, progress, result or error | 1 |
| API-JOB-02 | GET | `/files/{fileId}` | Job owner / in scope | Download a generated file (short-lived signed URL, e.g. 15 min) | 1 |
| API-JOB-03 | POST | `/files/uploads` | Logged in | Upload an Excel file for import (max 10 MB, `.xlsx` only, virus-scanned) | 1 |

### 9.22 AI Features (`API-AI`) — Phase 2

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-AI-01 | GET | `/schools/{schoolId}/at-risk-students?academicYearId=` | `RESULT_VIEW` | Students flagged for falling scores or frequent absence, with the reasons | 2 |
| API-AI-02 | POST | `/student-results/{resultId}/comment-suggestion` | Homeroom teacher | Suggested report-book comment; teacher edits before saving | 2 |
| API-AI-03 | POST | `/me/assistant/messages` | Parent | Parent chatbot: answers only about own children's data | 2 |

**AI rules:** AI only suggests, people decide · only the minimum data is sent to the AI provider (no names or IDs where possible) · every AI call is logged · AI endpoints have their own rate limits and a timeout, and the rest of the system works if AI is down.

### 9.23 System (`API-SYS`)

| ID | Method | Path | Permission | Description | Phase |
|---|---|---|---|---|---|
| API-SYS-01 | GET | `/health/live` · `/health/ready` | Internal only | Liveness / readiness for the load balancer and Kubernetes | 1 |
| API-SYS-02 | GET | `/metrics` | Internal only | Prometheus metrics (not public) | 1 |

---

## 10. Security Requirements

| # | Requirement |
|---|---|
| SEC-01 | HTTPS only (TLS 1.2+), HSTS enabled |
| SEC-02 | Every endpoint is authenticated except those marked *Public* |
| SEC-03 | Authorization checks in the service layer **and** database row-level security (§4) |
| SEC-04 | Validate all input (types, lengths, ranges, enums) and reject unknown fields |
| SEC-05 | Parameterized SQL only; no string-built queries (OWASP A03) |
| SEC-06 | Sensitive student fields (ethnicity, disability, ID Poor) only with `STUDENT_SENSITIVE_VIEW`; never in logs, exports need the same permission |
| SEC-07 | Phone numbers masked in lists (`012 *** 678`); full value only on the detail screen with permission |
| SEC-08 | Logs never contain passwords, tokens, OTP codes or full personal records |
| SEC-09 | File uploads: type and size checks, virus scan, stored outside the web root |
| SEC-10 | CORS: only the Next.js domain(s) |
| SEC-11 | Security headers on all responses (`X-Content-Type-Options`, `Content-Security-Policy` on the frontend) |
| SEC-12 | Audit log for all data changes and all role / permission changes (§8) |
| SEC-13 | ⚠️ Data location follows MoEYS / government rules on where student data may be stored |

---

## 11. Non-Functional Requirements

| # | Area | Requirement |
|---|---|---|
| NFR-01 | Availability | 99.5% monthly during school hours (6:00–18:00), planned maintenance outside them |
| NFR-02 | Scalability | Backend servers are stateless and scale horizontally (Kubernetes autoscaling) |
| NFR-03 | Performance | Targets in §6.1 and §6.2, proven by load tests (k6 / Gatling) on 10,000-school-size test data |
| NFR-04 | Degradation | If Redis, the read replica, Telegram or AI is down, core functions (login, attendance, scores) keep working |
| NFR-05 | Observability | Structured JSON logs with `requestId`, metrics per endpoint (rate, errors, latency), distributed tracing (OpenTelemetry), alerts on p95 and error rate |
| NFR-06 | Documentation | OpenAPI 3 spec generated from the code (springdoc), published for the frontend team; it must match this document |
| NFR-07 | Compatibility | Next.js frontend works on low-end Android phones and slow 3G/4G connections; API responses compressed (gzip / brotli) |
| NFR-08 | Backups | Daily full backup + continuous WAL backup (restore to any minute) |

---

## 12. Summary of Endpoint Count

| Module | Endpoints | Phase 1 |
|---|---|---|
| Auth (AUTH) | 12 | 11 |
| Locations + Reference (LOC, REF) | 10 | 10 |
| Schools, Users, Staff (SCH, USR, STF) | 22 | 22 |
| Students & Guardians (STU) | 14 | 13 |
| Calendar & Curriculum (CAL, CUR) | 13 | 13 |
| Classes (CLS) | 12 | 12 |
| Attendance, Scores, Results (ATT, SCO, RES) | 19 | 19 |
| National exams, Transfers, Scholarships (NEX, TRF, SCL) | 13 | 10 |
| Communication, Parent (COM, PAR) | 13 | 13 |
| Reports, Audit, Jobs, System (RPT, AUD, JOB, SYS) | 14 | 13 |
| AI (AI) | 3 | 0 (Phase 2) |
| **Total** | **145** | **136** |

---

## 13. Open Questions

1. All ⚠️ items from [DATABASE_DESIGN.md §10](DATABASE_DESIGN.md#10-questions-to-confirm-with-a-school--moeys-️) still open: max score and coefficient values, mention bands, track start grade, academic calendar, certificates. (Decided: ties in ranking, average formula, attendance per day, student ID, transfer letter.)
2. ~~How many days back may a teacher enter or correct attendance?~~ **Decided (AMB-001): 3 days**; older dates only by the director (FR-ATT-003).
3. ~~Is period locking national or per school?~~ **Decided (AMB-002): per school**, by the director. API-CAL-06 / 07 use the per-school path `/schools/{schoolId}/assessment-periods/{id}/lock` (see note in §9.8) (FR-SCO-004).
4. ~~Who may create schools?~~ **Decided (RES-001): the super admin** (system operator), since this is the owner's own product (FR-ADM-001).
5. ~~Which students get logins?~~ **Decided (AMB-004): upper secondary (grades 10–12) only** (FR-PAR-003).
6. ~~Is SMS needed in Phase 1?~~ **Decided (2026-12-03): no SMS.** Password reset by Telegram, or by the school admin for users without Telegram.
7. Which district / provincial report forms must be exported, and in which format (API-RPT-06)?

---

## 14. Next Steps

1. Review this document together with the database design and answer §13.
2. Turn it into an **OpenAPI 3** file (`docs/specs/openapi.yaml`) for the frontend and backend teams.
3. Map each `API-*` ID to requirements (REQ-IDs) in the requirements specification and the traceability matrix.
4. Build in this order: Auth → Reference data → Schools / Users / Staff → Students / Classes → Attendance → Scores / Results → Parent endpoints → Reports.

---

## Appendix A: Error Message Catalog

This is the **single list of all API error codes** and the message the user sees for each, in Khmer and English.

> ⚠️ The Khmer messages are a first draft. A native Khmer speaker (ideally a teacher) must review them before release, so the wording is natural and matches the terms used in schools.

### A.1 How Error Messages Work

| # | Rule |
|---|---|
| ERR-01 | The server returns the message in the language from `Accept-Language` (`km` default, `en`). `title` = short message, `detail` = message with values filled in |
| ERR-02 | Message texts live in the backend message files `messages_km.properties` and `messages_en.properties`, keyed by `error.<CODE>` (e.g. `error.SCORE_OUT_OF_RANGE`). No message text is hard-coded in Java classes |
| ERR-03 | `{placeholders}` are filled by the server. Values typed by users (names, class names) are escaped before they are put into a message |
| ERR-04 | **The frontend decides what to do from `code`, never from the message text** (the text can change or be translated) |
| ERR-05 | Field problems are returned in `errors[]` with the field path, so the frontend shows the message **next to that field** (§A.14) |
| ERR-06 | If the frontend receives a `code` it does not know, it shows the `INTERNAL_ERROR` message with the `requestId` |
| ERR-07 | 5xx errors always show the `requestId`, so support can find the problem in the logs |
| ERR-08 | **Decided (AMB-008):** Khmer messages show numbers with Khmer digits ០–៩ (e.g. "ពិន្ទុ ... ត្រូវនៅចន្លោះ ០ ដល់ ៥០"); English messages use 0–9. The server converts placeholder values when building a Khmer message; JSON number fields always stay plain numbers. Input accepts both ០–៩ and 0–9 |
| ERR-09 | Messages are short, polite and say **what to do next**. They never contain SQL, class names, stack traces, or whether an account exists |

**Login safety (no account guessing)**
- An unknown username and a wrong password give **the same** `INVALID_CREDENTIALS` message.
- The lockout counter is kept **per username in Redis, even for usernames that do not exist**, so `ACCOUNT_LOCKED` does not reveal whether an account exists.
- `ACCOUNT_DISABLED` is shown **only after the correct password** was entered.
- Password reset (`API-AUTH-06`) always answers "If this account exists, a code has been sent".

**Frontend actions used in the tables**

| Action | Meaning |
|---|---|
| **Field** | Show the message under the input field(s) |
| **Toast** | Short message at the top / bottom of the screen |
| **Dialog** | Message box the user must close or confirm |
| **Login** | Go to the login screen (keep the page the user was on, return after login) |
| **Refresh** | Call `/auth/refresh` silently and repeat the request; go to **Login** only if refresh fails |
| **Reload** | Offer a "Reload" button that loads the latest data |
| **Retry** | Offer a "Try again" button (after `Retry-After` if given) |
| **Page** | Show a full error page (not found / no permission) |

### A.2 General

| Code | HTTP | English | Khmer | Frontend |
|---|---|---|---|---|
| `INVALID_REQUEST` | 400 | The request is not valid. Please check and try again. | សំណើមិនត្រឹមត្រូវ។ សូមពិនិត្យ ហើយព្យាយាមម្តងទៀត។ | Toast |
| `VALIDATION_FAILED` | 422 | Some information is not correct. Please check the highlighted fields. | ព័ត៌មានខ្លះមិនត្រឹមត្រូវ។ សូមពិនិត្យកន្លែងដែលបានសម្គាល់។ | Field (from `errors[]`) |
| `SCOPE_REQUIRED` | 400 | Please choose a school or class first. | សូមជ្រើសរើសសាលា ឬថ្នាក់ជាមុនសិន។ | Toast |
| `NOT_FOUND` | 404 | The information you are looking for was not found. | រកមិនឃើញព័ត៌មានដែលអ្នកកំពុងស្វែងរកទេ។ | Page |
| `VERSION_CONFLICT` | 409 | Someone else changed this record. Please reload and try again. | មានអ្នកផ្សេងបានកែប្រែព័ត៌មាននេះ។ សូមផ្ទុកឡើងវិញ ហើយព្យាយាមម្តងទៀត។ | Dialog + Reload |
| `REQUEST_IN_PROGRESS` | 409 | Your request is already being processed. Please wait. | សំណើរបស់អ្នកកំពុងដំណើរការ។ សូមរង់ចាំ។ | Toast (same `Idempotency-Key` still running) |
| `RATE_LIMITED` | 429 | Too many requests. Please wait {seconds} seconds and try again. | សំណើច្រើនពេក។ សូមរង់ចាំ {seconds} វិនាទី ហើយព្យាយាមម្តងទៀត។ | Toast + Retry |
| `INTERNAL_ERROR` | 500 | Something went wrong. Please try again. If it continues, contact support with code {requestId}. | មានបញ្ហាកើតឡើង។ សូមព្យាយាមម្តងទៀត។ បើនៅតែមានបញ្ហា សូមទាក់ទងផ្នែកជំនួយ ដោយផ្តល់លេខកូដ {requestId}។ | Dialog + Retry |
| `SERVICE_UNAVAILABLE` | 503 | The system is busy. Please try again in a few minutes. | ប្រព័ន្ធកំពុងរវល់។ សូមព្យាយាមម្តងទៀតក្នុងរយៈពេលពីរបីនាទីទៀត។ | Dialog + Retry |
| `MAINTENANCE` | 503 | The system is under maintenance until {time}. | ប្រព័ន្ធកំពុងថែទាំរហូតដល់ម៉ោង {time}។ | Page |
| `IDEMPOTENCY_KEY_REUSED` | 422 | This request key was already used for a different request. Please try again. | លេខកូដសំណើនេះត្រូវបានប្រើរួចហើយសម្រាប់សំណើផ្សេង។ សូមព្យាយាមម្តងទៀត។ | Toast (client bug: new `Idempotency-Key` per new request) — added Sprint 1 |

### A.3 Login and Account

| Code | HTTP | English | Khmer | Frontend |
|---|---|---|---|---|
| `UNAUTHENTICATED` | 401 | Please log in to continue. | សូមចូលប្រើប្រព័ន្ធ ដើម្បីបន្ត។ | Login |
| `TOKEN_EXPIRED` | 401 | Your session has expired. Please log in again. | សម័យប្រើប្រាស់របស់អ្នកបានផុតកំណត់។ សូមចូលម្តងទៀត។ | Refresh (message only if refresh fails) |
| `SESSION_REVOKED` | 401 | You were logged out on this device. Please log in again. | អ្នកត្រូវបានចាកចេញពីឧបករណ៍នេះ។ សូមចូលម្តងទៀត។ | Login |
| `INVALID_CREDENTIALS` | 401 | Wrong username or password. | ឈ្មោះអ្នកប្រើ ឬពាក្យសម្ងាត់មិនត្រឹមត្រូវ។ | Field (form level) |
| `ACCOUNT_LOCKED` | 423 | Too many wrong passwords. Please try again in {minutes} minutes. | បញ្ចូលពាក្យសម្ងាត់ខុសច្រើនដងពេក។ សូមព្យាយាមម្តងទៀតក្នុងរយៈពេល {minutes} នាទីទៀត។ | Field (form level) |
| `ACCOUNT_DISABLED` | 403 | Your account is disabled. Please contact your school. | គណនីរបស់អ្នកត្រូវបានបិទ។ សូមទាក់ទងសាលារបស់អ្នក។ | Dialog |
| `PASSWORD_CHANGE_REQUIRED` | 403 | Please change your password before continuing. | សូមប្តូរពាក្យសម្ងាត់របស់អ្នក មុននឹងបន្ត។ | Go to change-password screen |
| `WRONG_CURRENT_PASSWORD` | 422 | Your current password is not correct. | ពាក្យសម្ងាត់បច្ចុប្បន្នរបស់អ្នកមិនត្រឹមត្រូវ។ | Field |
| `WEAK_PASSWORD` | 422 | Password must have at least {min} characters. | ពាក្យសម្ងាត់ត្រូវមានយ៉ាងហោចណាស់ {min} តួអក្សរ។ | Field |
| `PASSWORD_SAME_AS_OLD` | 422 | The new password must be different from the old one. | ពាក្យសម្ងាត់ថ្មីត្រូវខុសពីពាក្យសម្ងាត់ចាស់។ | Field |
| `INVALID_CODE` | 422 | The code is wrong or has expired. | លេខកូដមិនត្រឹមត្រូវ ឬផុតកំណត់ហើយ។ | Field |
| `CODE_ATTEMPTS_EXCEEDED` | 429 | Too many wrong codes. Please request a new code. | បញ្ចូលលេខកូដខុសច្រើនដងពេក។ សូមស្នើសុំលេខកូដថ្មី។ | Field + "Send new code" button |
| `CSRF_INVALID` | 403 | Please reload the page and try again. | សូមផ្ទុកទំព័រឡើងវិញ ហើយព្យាយាមម្តងទៀត។ | Reload |

Success message for password reset request (not an error, always the same): *"If this account exists, a code has been sent."* / *"ប្រសិនបើគណនីនេះមាន លេខកូដត្រូវបានផ្ញើទៅហើយ។"*

### A.4 Permissions

| Code | HTTP | English | Khmer | Frontend |
|---|---|---|---|---|
| `FORBIDDEN` | 403 | You do not have permission to do this. | អ្នកមិនមានសិទ្ធិធ្វើសកម្មភាពនេះទេ។ | Page or Toast |
| `NOT_ASSIGNED_TO_CLASS` | 403 | You are not assigned to teach this class. | អ្នកមិនត្រូវបានចាត់តាំងឲ្យបង្រៀនថ្នាក់នេះទេ។ | Toast |
| `NOT_ASSIGNED_TO_SUBJECT` | 403 | You are not assigned to teach {subject} in this class. | អ្នកមិនត្រូវបានចាត់តាំងឲ្យបង្រៀនមុខវិជ្ជា {subject} ក្នុងថ្នាក់នេះទេ។ | Toast |
| `ROLE_NOT_ALLOWED` | 403 | You cannot give a role higher than your own. | អ្នកមិនអាចផ្តល់តួនាទីខ្ពស់ជាងតួនាទីរបស់អ្នកបានទេ។ | Field |
| `ROLE_SCOPE_MISMATCH` | 422 | The role {role} must be linked to a {scopeType}. | តួនាទី {role} ត្រូវភ្ជាប់ជាមួយ{scopeType}។ | Field |
| `SENSITIVE_DATA_FORBIDDEN` | 403 | You do not have permission to see this sensitive information. | អ្នកមិនមានសិទ្ធិមើលព័ត៌មានសម្ងាត់នេះទេ។ | Hide the section |
| `ROLE_ALREADY_ASSIGNED` | 409 | This user already has this role. | អ្នកប្រើនេះមានតួនាទីនេះរួចហើយ។ | Toast — added Sprint 1 |

`{scopeType}` is one of: school / សាលា · district / ស្រុក · province / ខេត្ត.

> `OUT_OF_SCOPE` is used only in logs. Users always get `NOT_FOUND`, so IDs from other schools cannot be probed (§4).

### A.5 Schools, Users, Staff, Students

| Code | HTTP | English | Khmer | Frontend |
|---|---|---|---|---|
| `DUPLICATE_CODE` | 409 | {field} "{value}" is already used. | {field} "{value}" ត្រូវបានប្រើរួចហើយ។ | Field |
| `USERNAME_TAKEN` | 409 | This username is already taken. | ឈ្មោះអ្នកប្រើនេះមានគេប្រើរួចហើយ។ | Field |
| `PHONE_TAKEN` | 409 | This phone number is already used by another account. | លេខទូរស័ព្ទនេះត្រូវបានប្រើដោយគណនីផ្សេងរួចហើយ។ | Field |
| `POSSIBLE_DUPLICATE_STUDENT` | 409 | A student with the same name and date of birth already exists ({studentCode}). Please check before creating a new one. | មានសិស្សដែលមានឈ្មោះ និងថ្ងៃខែឆ្នាំកំណើតដូចគ្នារួចហើយ ({studentCode})។ សូមពិនិត្យមុននឹងបង្កើតថ្មី។ | Dialog: "Open existing" / "Create anyway" (resend with `confirmDuplicate: true`) |
| `PRIMARY_GUARDIAN_EXISTS` | 409 | This student already has a main contact. | សិស្សនេះមានអ្នកទំនាក់ទំនងចម្បងរួចហើយ។ | Field |
| `GUARDIAN_ALREADY_LINKED` | 409 | This guardian is already linked to this student. | អាណាព្យាបាលនេះត្រូវបានភ្ជាប់ជាមួយសិស្សនេះរួចហើយ។ | Toast |
| `STAFF_ALREADY_ASSIGNED` | 409 | This staff member already works at this school. | បុគ្គលិកនេះកំពុងធ្វើការនៅសាលានេះរួចហើយ។ | Toast |
| `SCHOOL_INACTIVE` | 409 | This school is not active. | សាលានេះមិនដំណើរការទេ។ | Toast |
| `CANNOT_DISABLE_SELF` | 422 | You cannot disable your own account. | អ្នកមិនអាចបិទគណនីផ្ទាល់ខ្លួនបានទេ។ | Toast |

### A.6 Academic Calendar and Curriculum

| Code | HTTP | English | Khmer | Frontend |
|---|---|---|---|---|
| `NO_CURRENT_YEAR` | 409 | No current academic year is set. Please contact the administrator. | មិនទាន់មានឆ្នាំសិក្សាបច្ចុប្បន្នទេ។ សូមទាក់ទងអ្នកគ្រប់គ្រងប្រព័ន្ធ។ | Page |
| `INVALID_DATE_RANGE` | 422 | The end date must be after the start date. | ថ្ងៃបញ្ចប់ត្រូវនៅក្រោយថ្ងៃចាប់ផ្តើម។ | Field |
| `ACADEMIC_YEAR_OVERLAP` | 422 | These dates overlap with academic year {name}. | កាលបរិច្ឆេទទាំងនេះជាន់គ្នាជាមួយឆ្នាំសិក្សា {name}។ | Field |
| `MENTION_BANDS_INVALID` | 422 | Mention bands must cover 0–100% with no gaps or overlaps. | កម្រិតនិទ្ទេសត្រូវគ្របដណ្តប់ពី 0 ដល់ 100% ដោយគ្មានចន្លោះ ឬជាន់គ្នា។ | Field |
| `CURRICULUM_IN_USE` | 409 | This subject already has scores and cannot be removed. You can mark it inactive instead. | មុខវិជ្ជានេះមានពិន្ទុរួចហើយ មិនអាចលុបបានទេ។ អ្នកអាចកំណត់វាថាមិនប្រើវិញ។ | Dialog |
| `UNLOCK_REASON_REQUIRED` | 422 | Please give a reason for unlocking. | សូមបញ្ជាក់មូលហេតុនៃការដោះសោ។ | Field |

### A.7 Classes and Enrollments

| Code | HTTP | English | Khmer | Frontend |
|---|---|---|---|---|
| `CLASS_NAME_TAKEN` | 409 | Class {name} already exists in this school for this year. | ថ្នាក់ {name} មានរួចហើយនៅក្នុងសាលានេះសម្រាប់ឆ្នាំនេះ។ | Field |
| `ALREADY_ENROLLED` | 409 | {studentName} is already studying in class {className} ({schoolName}). | {studentName} កំពុងសិក្សានៅថ្នាក់ {className} ({schoolName}) រួចហើយ។ | Dialog (suggest a transfer if another school) |
| `ENROLLMENT_NOT_ACTIVE` | 409 | This student is no longer active in this class. | សិស្សនេះលែងសិក្សានៅក្នុងថ្នាក់នេះហើយ។ | Toast + Reload |
| `GRADE_MISMATCH` | 422 | The student cannot be moved to a class of a different grade. | មិនអាចផ្លាស់សិស្សនេះទៅថ្នាក់ដែលមានកម្រិតថ្នាក់ខុសគ្នាបានទេ។ | Toast |
| `LEAVE_REASON_REQUIRED` | 422 | Please give the reason the student left. | សូមបញ្ជាក់មូលហេតុដែលសិស្សឈប់រៀន។ | Field |
| `CLASS_HAS_STUDENTS` | 409 | This class has students and cannot be deleted. | ថ្នាក់នេះមានសិស្ស មិនអាចលុបបានទេ។ | Dialog |
| `PROMOTION_INCOMPLETE` | 409 | {count} students do not have a year result yet. | សិស្សចំនួន {count} នាក់មិនទាន់មានលទ្ធផលប្រចាំឆ្នាំនៅឡើយទេ។ | Dialog with the list |
| `TEACHER_NOT_IN_SCHOOL` | 422 | {teacherName} does not work at this school. | {teacherName} មិនបានធ្វើការនៅសាលានេះទេ។ | Field |

### A.8 Attendance

| Code | HTTP | English | Khmer | Frontend |
|---|---|---|---|---|
| `ATTENDANCE_DATE_IN_FUTURE` | 422 | You cannot take attendance for a future date. | មិនអាចស្រង់វត្តមានសម្រាប់ថ្ងៃខាងមុខបានទេ។ | Field |
| `ATTENDANCE_TOO_OLD` | 422 | Attendance can only be changed within {days} days. Please ask the school director. | អាចកែវត្តមានបានតែក្នុងរយៈពេល {days} ថ្ងៃប៉ុណ្ណោះ។ សូមស្នើសុំទៅនាយកសាលា។ | Dialog |
| `ATTENDANCE_OUTSIDE_YEAR` | 422 | This date is outside the academic year. | កាលបរិច្ឆេទនេះនៅក្រៅឆ្នាំសិក្សា។ | Field |
| `ATTENDANCE_NOT_SCHOOL_DAY` | 422 | {date} is not a school day (no classes that day, or a public holiday). | ថ្ងៃទី {date} មិនមែនជាថ្ងៃសិក្សាទេ (ថ្ងៃឈប់សម្រាក ឬថ្ងៃបុណ្យ)។ | Field. Added Sprint 3 (PM 2026-12-07: Mon–Sat + holidays) |
| `STUDENT_NOT_IN_CLASS` | 422 | {studentName} was not in this class on {date}. | {studentName} មិនបានសិក្សានៅក្នុងថ្នាក់នេះនៅថ្ងៃទី {date} ទេ។ | Field (on that row) |
| `INVALID_SESSION` | 422 | This class has no {session} session. | ថ្នាក់នេះមិនមានវេន{session}ទេ។ | Toast. **Not used in Phase 1**: attendance is per day (BR-020) |

`{session}`: morning / ព្រឹក · afternoon / រសៀល · full day / ពេញមួយថ្ងៃ.

### A.9 Scores

| Code | HTTP | English | Khmer | Frontend |
|---|---|---|---|---|
| `SCORE_OUT_OF_RANGE` | 422 | Score for {subject} must be between 0 and {max}. | ពិន្ទុមុខវិជ្ជា {subject} ត្រូវនៅចន្លោះ 0 ដល់ {max}។ | Field (on that row) |
| `SCORE_REQUIRED` | 422 | Enter a score or mark the student absent. | សូមបញ្ចូលពិន្ទុ ឬសម្គាល់ថាសិស្សអវត្តមាន។ | Field |
| `SCORE_WITH_ABSENT` | 422 | A student marked absent cannot have a score. | សិស្សដែលបានសម្គាល់ថាអវត្តមាន មិនអាចមានពិន្ទុបានទេ។ | Field |
| `SCORE_TOO_MANY_DECIMALS` | 422 | Scores can have at most {n} decimal places. | ពិន្ទុអាចមានខ្ទង់ទសភាគច្រើនបំផុត {n} ខ្ទង់។ | Field |
| `SUBJECT_NOT_IN_CURRICULUM` | 422 | {subject} is not taught in grade {grade}. | មុខវិជ្ជា {subject} មិនមាននៅក្នុងកម្មវិធីសិក្សាថ្នាក់ទី {grade} ទេ។ | Toast |
| `PERIOD_LOCKED` | 409 | {period} is locked. Scores can no longer be changed. | {period} ត្រូវបានចាក់សោហើយ។ មិនអាចកែពិន្ទុបានទៀតទេ។ | Dialog; sheet becomes read-only |
| `PERIOD_WRONG_YEAR` | 422 | This test belongs to another academic year. | ការប្រឡងនេះជារបស់ឆ្នាំសិក្សាផ្សេង។ | Toast |

### A.10 Results and Report Books

| Code | HTTP | English | Khmer | Frontend |
|---|---|---|---|---|
| `SCORES_INCOMPLETE` | 409 | Scores are missing for {count} subjects: {subjects}. | ពិន្ទុនៅខ្វះសម្រាប់មុខវិជ្ជាចំនួន {count}៖ {subjects}។ | Dialog with the list |
| `RESULTS_NOT_CALCULATED` | 409 | Please calculate results before publishing. | សូមគណនាលទ្ធផលមុននឹងផ្សព្វផ្សាយ។ | Dialog |
| `RESULTS_ALREADY_PUBLISHED` | 409 | Results are already published. Confirm to calculate and publish them again. | លទ្ធផលត្រូវបានផ្សព្វផ្សាយរួចហើយ។ សូមបញ្ជាក់ ដើម្បីគណនា និងផ្សព្វផ្សាយម្តងទៀត។ | Dialog: confirm (resend with `confirmRepublish: true`) |
| `PERIOD_NOT_LOCKED` | 409 | Lock {period} before calculating results. | សូមចាក់សោ {period} មុននឹងគណនាលទ្ធផល។ | Dialog: offer to lock (S4-T05; results only from locked scores) |
| `CALCULATION_IN_PROGRESS` | 409 | Results for this school are already being calculated. Please wait. | លទ្ធផលសម្រាប់សាលានេះកំពុងត្រូវបានគណនា។ សូមរង់ចាំ។ | Toast + show running job |
| `RESULT_NOT_PUBLISHED` | 404 | Results are not published yet. | លទ្ធផលមិនទាន់ត្រូវបានផ្សព្វផ្សាយនៅឡើយទេ។ | Empty state on parent screen |
| `COMMENT_LOCKED` | 409 | Comments cannot be changed after results are published. | មិនអាចកែមតិយោបល់បានទេ បន្ទាប់ពីលទ្ធផលត្រូវបានផ្សព្វផ្សាយ។ | Toast |

### A.11 Transfers and Certificates

| Code | HTTP | English | Khmer | Frontend |
|---|---|---|---|---|
| `TRANSFER_ALREADY_PENDING` | 409 | This student already has a transfer waiting for approval. | សិស្សនេះមានសំណើផ្ទេរកំពុងរង់ចាំការអនុម័តរួចហើយ។ | Dialog |
| `TRANSFER_NOT_PENDING` | 409 | This transfer has already been {status}. | សំណើផ្ទេរនេះត្រូវបាន{status}រួចហើយ។ | Toast + Reload |
| `TRANSFER_SAME_SCHOOL` | 422 | The student cannot be transferred to the same school. | មិនអាចផ្ទេរសិស្សទៅសាលាដដែលបានទេ។ | Field |
| `TRANSFER_REASON_REQUIRED` | 422 | Please give a reason for rejecting the transfer. | សូមបញ្ជាក់មូលហេតុនៃការបដិសេធការផ្ទេរ។ | Field |

`{status}`: accepted / អនុម័ត · rejected / បដិសេធ · cancelled / លុបចោល.

### A.12 Files, Imports and Jobs

| Code | HTTP | English | Khmer | Frontend |
|---|---|---|---|---|
| `FILE_TOO_LARGE` | 413 | The file is too large. Maximum size is {maxMb} MB. | ឯកសារធំពេក។ ទំហំអតិបរមាគឺ {maxMb} MB។ | Field |
| `UNSUPPORTED_FILE_TYPE` | 415 | Only {types} files are allowed. | អនុញ្ញាតតែឯកសារប្រភេទ {types} ប៉ុណ្ណោះ។ | Field |
| `FILE_REJECTED` | 422 | This file was rejected by the security check. | ឯកសារនេះត្រូវបានបដិសេធដោយការត្រួតពិនិត្យសុវត្ថិភាព។ | Field |
| `IMPORT_TEMPLATE_INVALID` | 422 | The file does not match the template. Please download the latest template. | ឯកសារមិនត្រូវនឹងគំរូទេ។ សូមទាញយកគំរូចុងក្រោយ។ | Dialog + template link |
| `IMPORT_ROW_ERRORS` | 422 | {count} rows have errors. Nothing was imported. Download the error report to fix them. | មានជួរដេកចំនួន {count} មានកំហុស។ គ្មានទិន្នន័យណាមួយត្រូវបាននាំចូលទេ។ សូមទាញយករបាយការណ៍កំហុស ដើម្បីកែតម្រូវ។ | Dialog + download error file |
| `JOB_FAILED` | — (in job status) | The task could not be finished. Please try again. | កិច្ចការនេះមិនអាចបញ្ចប់បានទេ។ សូមព្យាយាមម្តងទៀត។ | Dialog + Retry |
| `FILE_LINK_EXPIRED` | 410 | This download link has expired. Please create the file again. | តំណទាញយកនេះផុតកំណត់ហើយ។ សូមបង្កើតឯកសារម្តងទៀត។ | Toast |

**Import error report:** each failing row lists `row`, `column` and a field code from §A.14 (e.g. *Row 12, Date of birth: not a valid date*), in the user's language.

### A.13 Telegram and AI

| Code | HTTP | English | Khmer | Frontend |
|---|---|---|---|---|
| `TELEGRAM_ALREADY_LINKED` | 409 | This Telegram account is already linked to another user. | គណនី Telegram នេះត្រូវបានភ្ជាប់ជាមួយអ្នកប្រើម្នាក់ទៀតរួចហើយ។ | Dialog |
| `TELEGRAM_NOT_LINKED` | 409 | Your account is not linked to Telegram yet. | គណនីរបស់អ្នកមិនទាន់បានភ្ជាប់ជាមួយ Telegram នៅឡើយទេ។ | Show "Link Telegram" button |
| `AI_UNAVAILABLE` | 503 | The AI assistant is not available right now. Please try again later. | ជំនួយការ AI មិនអាចប្រើបាននៅពេលនេះទេ។ សូមព្យាយាមម្តងទៀតពេលក្រោយ។ | Toast (rest of the screen still works) |

**Telegram bot replies** use the same codes and messages, sent as plain text in the parent's language.

### A.14 Field Validation Codes (inside `errors[]`)

`{field}` is the field's label in the user's language (e.g. *Date of birth* / *ថ្ងៃខែឆ្នាំកំណើត*), taken from the message files (`field.<name>`).

| Code | English | Khmer |
|---|---|---|
| `REQUIRED` | {field} is required. | សូមបញ្ចូល{field}។ |
| `TOO_SHORT` | {field} must have at least {min} characters. | {field} ត្រូវមានយ៉ាងហោចណាស់ {min} តួអក្សរ។ |
| `TOO_LONG` | {field} must have at most {max} characters. | {field} ត្រូវមានយ៉ាងច្រើន {max} តួអក្សរ។ |
| `INVALID_FORMAT` | {field} is not in the correct format. | ទម្រង់{field}មិនត្រឹមត្រូវ។ |
| `INVALID_VALUE` | {field} has a value that is not allowed. | តម្លៃ{field}មិនត្រូវបានអនុញ្ញាតទេ។ |
| `MIN_VALUE` | {field} must be at least {min}. | {field} ត្រូវតែយ៉ាងតិច {min}។ |
| `MAX_EXCEEDED` | {field} must not be more than {max}. | {field} មិនត្រូវលើសពី {max} ទេ។ |
| `INVALID_DATE` | {field} is not a valid date. | {field} មិនមែនជាកាលបរិច្ឆេទត្រឹមត្រូវទេ។ |
| `DATE_IN_FUTURE` | {field} cannot be in the future. | {field} មិនអាចជាថ្ងៃខាងមុខបានទេ។ |
| `INVALID_PHONE` | Phone number is not valid (e.g. 012 345 678). | លេខទូរស័ព្ទមិនត្រឹមត្រូវ (ឧ. 012 345 678)។ |
| `INVALID_EMAIL` | Email address is not valid. | អាសយដ្ឋានអ៊ីមែលមិនត្រឹមត្រូវ។ |
| `UNKNOWN_FIELD` | Unknown field: {field}. | មិនស្គាល់វាល៖ {field}។ |

**Example: one field error**

```json
{
  "status": 422,
  "code": "VALIDATION_FAILED",
  "title": "ព័ត៌មានខ្លះមិនត្រឹមត្រូវ។ សូមពិនិត្យកន្លែងដែលបានសម្គាល់។",
  "requestId": "c0a8012e-7f3b-4d1e",
  "errors": [
    { "field": "dateOfBirth", "code": "DATE_IN_FUTURE", "message": "ថ្ងៃខែឆ្នាំកំណើត មិនអាចជាថ្ងៃខាងមុខបានទេ។" },
    { "field": "guardians[0].phone", "code": "INVALID_PHONE", "message": "លេខទូរស័ព្ទមិនត្រឹមត្រូវ (ឧ. 012 345 678)។" }
  ]
}
```

### A.15 Count

| Group | Codes |
|---|---|
| General (A.2) | 11 |
| Login and account (A.3) | 13 |
| Permissions (A.4) | 7 |
| Schools, users, staff, students (A.5) | 9 |
| Calendar and curriculum (A.6) | 6 |
| Classes and enrollments (A.7) | 8 |
| Attendance (A.8) | 5 |
| Scores (A.9) | 7 |
| Results (A.10) | 6 |
| Transfers (A.11) | 4 |
| Files, imports, jobs (A.12) | 7 |
| Telegram and AI (A.13) | 3 |
| Field codes (A.14) | 12 |
| **Total** | **98** |
