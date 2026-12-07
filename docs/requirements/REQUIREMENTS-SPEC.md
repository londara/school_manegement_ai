# Requirements Specification — School Management System (Cambodian Public Schools)

> **Version**: 1.0
> **Date**: 2026-12-03
> **Inputs**: [PROJECT-PROPOSAL.md](../planning/PROJECT-PROPOSAL.md), [BUSINESS-REQUIREMENTS.md](../planning/BUSINESS-REQUIREMENTS.md) (both APPROVED 2026-12-03), [DATABASE_DESIGN.md](../plans/DATABASE_DESIGN.md), [API_REQUIREMENTS.md](../plans/API_REQUIREMENTS.md)
> **Traceability matrix**: [requirements-matrix.csv](requirements-matrix.csv)
> **Questions log**: [questions-log.md](questions-log.md)
> **Use cases**: [use-cases/](use-cases/)
> **Status**: **APPROVED (G1)**, 2026-12-03

---

## 1. Overview

This document turns the approved proposal and business rules into **Functional**, **Non-Functional** and **Constraint** requirements, each with an ID, a MoSCoW priority, a source and a verification method. Every requirement maps to at least one use case (no orphans); the full mapping is in [requirements-matrix.csv](requirements-matrix.csv).

**Scope of this release:** Phase 1 = pilot in 1–3 Cambodian public schools (one per level), built on a design that scales to 10,000+ schools. Owner and approver: the PM (independent product).

### 1.1 Classification

| Type | Prefix | Meaning |
|---|---|---|
| Functional Requirement | `FR-<AREA>-NNN` | What the system must do |
| Non-Functional Requirement | `NFR-<AREA>-NN` | Quality the system must have |
| Constraint | `CONST-<AREA>-NN` | Fixed condition that cannot change in this release |
| Use Case | `UC-NNN` | A user scenario; details in `use-cases/UC-NNN.md` |

### 1.2 Priority (MoSCoW)

| Level | Meaning |
|---|---|
| Must | Required for the pilot release |
| Should | Strongly wanted in the pilot; may slip only with PM approval |
| Could | If time allows; otherwise next release (design must not block it) |
| Won't | Not in this release |

### 1.3 Verification Methods

| Method | Meaning |
|---|---|
| Unit | Unit test (JUnit, **H2 in-memory DB** per CONST-TECH-04) / frontend component test |
| Integration | API test through Spring Boot with the database |
| E2E | End-to-end test through the Next.js UI |
| Load | Load test (k6 / Gatling) on 10,000-school-size test data |
| Security | Security audit / penetration test (Skill 05) |
| Review | Design, code or document review |
| Ops | Operational check (monitoring, restore test, drill) |

### 1.4 Decisions Made in This Step

| ID | Decision | Affects |
|---|---|---|
| AMB-001 | Teachers may enter / correct attendance up to **3 days** back; after that only the director | FR-ATT-003 |
| AMB-002 | Test periods are locked **per school** by the director | FR-SCO-004 |
| AMB-003 | Rank ties: **same rank, next rank skipped** (1, 2, 2, 4); stored as a setting | FR-RES-001 |
| AMB-004 | Student logins for **upper secondary (grades 10–12) only** | FR-PAR-003 |
| AMB-005 | School dashboard Must; **district dashboard / report Should**; province / national Could | FR-RPT-001..004 |
| AMB-006 | Hosting: **data center in Cambodia** (decided in Skill 03) | CONST-LEGAL-03 |
| AMB-007 | Audit log kept **5 years** | NFR-OPS-AUDIT |
| AMB-008 | Khmer screens, report books and Khmer messages show numbers with **Khmer digits ០–៩**; English uses 0–9; input accepts both | NFR-USE-01, NFR-USE-05 |

Details and the items still open with pilot schools: [questions-log.md](questions-log.md).

---

## 2. Functional Requirements

### 2.1 Authentication and Account (`FR-AUTH`) — UC-001

| REQ-ID | Requirement | Priority | Source | Verification |
|---|---|---|---|---|
| FR-AUTH-001 | A user can log in with username (or phone) and password. Wrong username and wrong password give the same message | Must | BR-055, API-AUTH-01 | Integration, E2E |
| FR-AUTH-002 | After 5 wrong passwords the account is locked for 15 minutes; the counter also applies to unknown usernames | Must | BR-055 | Integration |
| FR-AUTH-003 | New accounts get a temporary password and must change it at first login before using anything else | Must | BR-054, API-AUTH-05 | E2E |
| FR-AUTH-004 | Sessions use a 15-minute access token and a 30-day refresh token that is rotated on every use; reuse of an old refresh token ends the session | Must | API §3 | Integration |
| FR-AUTH-005 | A user can log out, log out of all devices, and see / end their own device sessions | Must | API-AUTH-03/04/10/11 | Integration |
| FR-AUTH-006 | A user with Telegram linked can reset their password with a 6-digit Telegram code (valid 10 minutes, 5 attempts, single use). The request always answers the same way, whether or not the account exists | Must | BR-058, API-AUTH-06/07 | Integration |
| FR-AUTH-007 | A school admin can give a user a new temporary password, unlock the account, or log the user out everywhere (for users without Telegram or a lost phone) | Must | BR-058, API-USR-07/08/09 | E2E |
| FR-AUTH-008 | Each user sees only the menus of their own roles (role-based menus; teacher menu phone-first) | Must | Proposal §5.1 | E2E |
| FR-AUTH-009 | A user can choose Khmer (default) or English; the choice is saved in the profile | Must | API §2 | E2E |

### 2.2 Administration and Setup (`FR-ADM`) — UC-002

| REQ-ID | Requirement | Priority | Source | Verification |
|---|---|---|---|---|
| FR-ADM-001 | The super admin (system operator) can create and edit schools and set which levels each school teaches | Must | Proposal (owner), API-SCH-* | E2E |
| FR-ADM-002 | Authorized users can create users and give roles. **The scope must match the role** (e.g. TEACHER needs a school), and a user cannot give a role higher than their own | Must | BR-050, BR-052, API-USR-05 | Integration |
| FR-ADM-003 | The super admin can change which permissions each role has, without code changes | Should | API-REF-06 | Integration |
| FR-ADM-004 | Schools can manage staff records and their school assignments; past assignments are kept as history | Must | DB §4.5, API-STF-* | E2E |
| FR-ADM-005 | The super admin can manage academic years (exactly one current), semesters and test periods | Must | BR-064, API-CAL-* | Integration |
| FR-ADM-006 | The super admin can set subjects and, **per academic year, grade and track**, the max score, coefficient and report order as data (no code change); rules can be copied to the next year | Must | BR-030 (PM confirmed), API-CUR-03/04/05 | Integration |
| FR-ADM-007 | The super admin can set mention bands per level and year; the system rejects bands that do not cover 0–100% with no gaps or overlaps (`MENTION_BANDS_INVALID`) | Must | BR-037 (PM confirmed), API-CUR-06 | Unit |
| FR-ADM-008 | The system can load provinces, districts and communes from the national gazetteer file and holds fixed reference data (levels, grades, tracks, roles) | Must | DB §7, API-LOC-04 | Integration |

### 2.3 Students and Guardians (`FR-STU`) — UC-003

| REQ-ID | Requirement | Priority | Source | Verification |
|---|---|---|---|---|
| FR-STU-001 | School staff can create and edit students. Each student has one lifelong record, identified by the **official student ID** (`student_code`, unique, checked against the official format set as a configurable pattern); the system warns about a possible duplicate (same name and date of birth) before creating | Must | BR-001, BR-003 | Integration |
| FR-STU-002 | Staff can link guardians to students (many-to-many, with relationship); each student has at most one main contact | Must | BR-005 | Integration |
| FR-STU-003 | Staff can import students, guardians and enrollments from an Excel template. If any row is wrong, nothing is imported and a row-by-row error report is given | Must | API-STU-12/13 | Integration |
| FR-STU-004 | Sensitive fields (ethnicity, disability, ID Poor) are shown and edited only by users with the sensitive-data permission | Must | BR-053 | Integration, Security |
| FR-STU-005 | Staff can search students in their school by part of the name (Khmer or Latin) or by code | Must | API §5 | Integration |
| FR-STU-006 | Staff can see a student's full timeline (grades, schools, results) from Grade 1 to Grade 12 | Should | DB §4.13, API-STU-11 | E2E |
| FR-STU-007 | Staff can record or import years studied before the system or at schools outside it | Should | BR-008, API-TRF-07/08 | Integration |
| FR-STU-008 | A student without an official ID yet gets a system temporary ID (`TMP-…`); staff later replace it with the official ID on the same record (history kept, change audited). Lists can show students still on a temporary ID | Must | BR-009 | Integration |

### 2.4 Classes and Enrollment (`FR-CLS`) — UC-003

| REQ-ID | Requirement | Priority | Source | Verification |
|---|---|---|---|---|
| FR-CLS-001 | Staff can create classes per school and year (grade, track, shift, homeroom teacher); a class name is unique per school and year | Must | DB §4.8, API-CLS-03 | Integration |
| FR-CLS-002 | Staff can enroll students in a class; a student can be ACTIVE in only one class at a time; students can be moved between classes of the same school and year | Must | BR-002, API-CLS-06/08 | Integration |
| FR-CLS-003 | Staff can mark a student as dropped out, with a required leave date and reason | Must | BR-004 | Integration |
| FR-CLS-004 | Staff can set one teacher per subject per class (homeroom teacher may teach all subjects in primary) | Must | DB §4.8, API-CLS-11 | Integration |
| FR-CLS-005 | At year end, staff record each student's result (promoted / repeat / graduated) and create next-year enrollments, after a preview; past years are never changed | Must | BR-006, BR-007, API-CLS-09 | Integration |
| FR-CLS-006 | A teacher sees a home screen with their classes and subjects for the current year | Must | API-CLS-12 | E2E |

### 2.5 Attendance (`FR-ATT`) — UC-004

| REQ-ID | Requirement | Priority | Source | Verification |
|---|---|---|---|---|
| FR-ATT-001 | A teacher takes attendance **once per class per day** by marking only late, absent-with-permission and absent-without-permission students; everyone else is present | Must | BR-020, BR-021, BR-022 | Integration, E2E |
| FR-ATT-002 | A teacher can take attendance only for classes assigned to them | Must | BR-023 | Integration |
| FR-ATT-003 | A teacher can enter or correct attendance for **today and up to 3 days back**; the director can correct any date in the academic year. Corrections of already-saved attendance are written to the audit log | Must | BR-025, AMB-001 (PM confirmed) | Integration |
| FR-ATT-004 | The system rejects future dates and dates outside the academic year, and counts a student only on dates they were enrolled in the class | Must | BR-024, BR-026 | Unit, Integration |
| FR-ATT-005 | The director sees, for any day, which classes have and have not taken attendance, with absence counts | Must | API-ATT-03 | E2E |
| FR-ATT-006 | The system gives monthly absence totals per student for the report book | Must | API-ATT-05 | Integration |
| FR-ATT-007 | Parents of absent students receive a Telegram message the same day | Should | BR-027 | Integration |

### 2.6 Scores (`FR-SCO`) — UC-005

| REQ-ID | Requirement | Priority | Source | Verification |
|---|---|---|---|---|
| FR-SCO-001 | A teacher can enter a subject's scores for a class and test period on one sheet. Each score is between 0 and the subject's max score; an absent student has no score | Must | BR-031, BR-033 | Unit, Integration |
| FR-SCO-002 | Scores can be entered only by the assigned teacher, only for subjects in the class's curriculum, and only for periods of the class's academic year | Must | BR-032 | Integration |
| FR-SCO-003 | A teacher can import a score sheet from Excel with the same checks | Should | API-SCO-05 | Integration |
| FR-SCO-004 | The **school director locks a test period for their school**; after locking, scores cannot change. Unlocking requires a reason and is audited | Must | BR-034, AMB-002 | Integration |
| FR-SCO-005 | The director sees which subjects of each class are complete for a period | Should | API-SCO-03 | E2E |

### 2.7 Results and Report Books (`FR-RES`) — UC-005

| REQ-ID | Requirement | Priority | Source | Verification |
|---|---|---|---|---|
| FR-RES-001 | The system calculates, in the background, each student's average (using coefficients), class rank and mention for a period, semester and year. **Semester** = (average of the semester's monthly tests + semester exam) ÷ 2; **year** = (Semester 1 + Semester 2) ÷ 2. Ties get the **same rank and the next rank is skipped** (1, 2, 2, 4). The weights and the tie rule are settings | Must | BR-035 (PM confirmed), BR-036 (PM confirmed), BR-037, AMB-003 | Unit, Integration |
| FR-RES-002 | Results can be published only after they are calculated and all subjects have scores; republishing needs confirmation | Must | BR-038 | Integration |
| FR-RES-003 | Staff can see the class ranking list (rank / class size, mention) | Must | API-RES-03 | E2E |
| FR-RES-004 | The system produces report books on screen and as PDF, for one student or a whole class | Must | API-RES-06/08/09 | Integration, E2E |
| FR-RES-005 | The homeroom teacher can write a comment per student until results are published | Should | BR-040 | Integration |
| FR-RES-006 | Schools can enter or import Grade 9 and Grade 12 national exam results from the official published results, linked to the student (no direct MoEYS connection) | Should | BR-041 (PM confirmed) | Integration |

### 2.8 Parents and Students (`FR-PAR`) — UC-006

| REQ-ID | Requirement | Priority | Source | Verification |
|---|---|---|---|---|
| FR-PAR-001 | A parent can link their Telegram account using a 6-digit code given by the school (valid 10 minutes) | Must | API-COM-06, DB §4.4 | Integration, E2E |
| FR-PAR-002 | A parent sees only their own children: summary, attendance by month, published results and report books | Must | BR-039, BR-051 | Integration, Security |
| FR-PAR-003 | **Upper-secondary students (grades 10–12)** can have a login and see only their own attendance and published results | Should | AMB-004 | E2E |
| FR-PAR-004 | Parents can ask the Telegram bot for attendance and results of their children | Should | API-COM-08 | Integration |
| FR-PAR-005 | Parents receive a Telegram message when new results are published | Should | API-RES-04 | Integration |

### 2.9 Transfers and Certificates (`FR-TRF`) — UC-007

| REQ-ID | Requirement | Priority | Source | Verification |
|---|---|---|---|---|
| FR-TRF-001 | The sending school can request a transfer; the student's enrollment ends (TRANSFERRED_OUT, or COMPLETED at the end of grade 6 or 9) | Must | BR-010 | Integration |
| FR-TRF-002 | The receiving school finds the same student by code, then accepts (creating a new enrollment on the same record) or rejects with a reason; the sender can cancel | Must | BR-011, BR-012 | Integration, E2E |
| FR-TRF-003 | A student can have only one transfer waiting for approval | Must | BR-013 | Unit |
| FR-TRF-004 | The official transfer letter number is recorded on every transfer (free text) and shown in the transfer history | Should | BR-014 | Integration |
| FR-TRF-005 | Staff can record certificates and diplomas a student received | Could | DB §4.13, API-TRF-05 | Integration |

### 2.10 Dashboards and Reports (`FR-RPT`) — UC-008

| REQ-ID | Requirement | Priority | Source | Verification |
|---|---|---|---|---|
| FR-RPT-001 | The director sees a school dashboard: students by grade and gender, today's attendance rate, classes missing attendance, score entry progress | Must | API-RPT-01 | E2E |
| FR-RPT-002 | A district officer sees a district dashboard and can export the enrollment report (total / female, repeaters, dropouts, ID Poor, disability) per school, year and grade to Excel / PDF **in the district office form layout**; transferred-out students are not counted twice | Should | BR-060, BR-061, BR-062 (PM confirmed), AMB-005 | Integration, Review (compare with the real form) |
| FR-RPT-003 | Provincial and national officers see the same statistics for their province / the country | Could | API-RPT-03/04, AMB-005 | Integration |
| FR-RPT-004 | Officers can see a dropout report (where and when students leave) | Could | API-RPT-07 | Integration |
| FR-RPT-005 | Report data is refreshed every night and every report shows when it was last refreshed | Should | API §9.19 | Integration |

### 2.11 Communication (`FR-COM`) — UC-009

| REQ-ID | Requirement | Priority | Source | Verification |
|---|---|---|---|---|
| FR-COM-001 | Authorized users can post announcements to all users, staff, parents or students of a school or class; officers only inside their scope; optionally sent by Telegram | Should | BR-063 | Integration |
| FR-COM-002 | Users see their in-app notifications and can mark them as read | Should | API-COM-04/05 | E2E |
| FR-COM-003 | Messages are sent only by Telegram and in-app; there is **no SMS** | Must | BR-058, CONST-TECH-05 | Review |

### 2.12 Operations (`FR-OPS`) — UC-010

| REQ-ID | Requirement | Priority | Source | Verification |
|---|---|---|---|---|
| FR-OPS-001 | Every change to students, enrollments, scores, results, transfers and roles is written to the audit log (who, when, before / after); authorized users can view it by record or by user | Must | BR-056, API-AUD-* | Integration |
| FR-OPS-002 | Long tasks (ranking, PDF, imports, exports, promotion) run in the background; users see progress and download results through short-lived links | Must | API §7, API-JOB-* | Integration |
| FR-OPS-003 | The system offers health and metrics endpoints for monitoring (not public) | Must | API-SYS-* | Ops |

### 2.13 AI Features (`FR-AI`) — UC-011 (Phase 2)

| REQ-ID | Requirement | Priority | Source | Verification |
|---|---|---|---|---|
| FR-AI-001 | At-risk student alerts (falling scores, frequent absences) with reasons | Won't | Proposal §4.3, BR-070 | — |
| FR-AI-002 | Suggested report book comments that the teacher edits | Won't | BR-070 | — |
| FR-AI-003 | Parent assistant answering only about own children | Won't | BR-071, BR-072 | — |

### 2.14 Not in This Release (`Won't`)

| REQ-ID | Item | Reason |
|---|---|---|
| FR-WONT-001 | SMS (any purpose) | PM decision: no SMS |
| FR-WONT-002 | Scholarships module | Later phase |
| FR-WONT-003 | Timetable | Later phase |
| FR-WONT-004 | Public certificate verification | Later phase |
| FR-WONT-005 | Student photos | Later phase |
| FR-WONT-006 | Native mobile app | Responsive web + Telegram cover the pilot |
| FR-WONT-007 | Offline attendance entry | Teachers may enter up to 3 days later instead (FR-ATT-003) |

---

## 3. Non-Functional Requirements

### 3.1 NFR-PERF (Performance)

| REQ-ID | Requirement | Measurement |
|---|---|---|
| NFR-PERF-01 | Cached reads (reference data, published results, report books): p95 ≤ 50 ms, p99 ≤ 150 ms | Load |
| NFR-PERF-02 | Normal reads (class list, attendance sheet, score sheet): p95 ≤ 200 ms, p99 ≤ 500 ms | Load |
| NFR-PERF-03 | Writes (save attendance, save scores): p95 ≤ 300 ms, p99 ≤ 800 ms | Load |
| NFR-PERF-04 | Search: p95 ≤ 300 ms | Load |
| NFR-PERF-05 | Background tasks answer `202 Accepted` in ≤ 200 ms; ranking for 10,000 schools finishes in ≤ 2 hours | Load |

### 3.2 NFR-SCALE (Scalability)

| REQ-ID | Requirement | Verification |
|---|---|---|
| NFR-SCALE-01 | Handles **1,000,000 users online at once** (~35,000 requests/s) with error rate < 0.1% | Load |
| NFR-SCALE-02 | Handles **100,000 teachers** saving attendance between 7:00 and 8:00 | Load |
| NFR-SCALE-03 | Backend servers keep no state between requests and scale horizontally | Review, Load |
| NFR-SCALE-04 | Large tables are partitioned by academic year; every list query is scoped to a school / class and uses keyset pagination (max 200 rows) | Review, Integration |
| NFR-SCALE-05 | Redis caching follows the cache rules in API §6.3 (what, how long, cleared after commit); attendance and scores being entered are never cached | Review, Integration |

### 3.3 NFR-SEC (Security)

| REQ-ID | Requirement | Verification |
|---|---|---|
| NFR-SEC-AUTH | Signed JWT access tokens (RS256 / ES256, 15 min); refresh tokens stored only as hashes and rotated; web tokens in HttpOnly, Secure, SameSite cookies with CSRF protection; passwords hashed with BCrypt or Argon2 | Security |
| NFR-SEC-MFA | Two-step login for directors and officers | **Could** · Security |
| NFR-SEC-ACCESS | Three-layer authorization: permission, scope, database row-level security; records outside scope return 404 | Security, Integration |
| NFR-SEC-PII | Children's personal data: sensitive fields need a separate permission, are never cached in shared caches or logged; phone numbers masked in lists; database and backups encrypted at rest; extra column encryption for ID Poor number and disability note **(Should; confirm in security ADR)** | Security |
| NFR-SEC-LOG | No passwords, tokens, codes or full personal records in logs | Security (static analysis) |
| NFR-SEC-CHANNEL | HTTPS only (TLS 1.2+, HSTS); CORS limited to the frontend domain; Telegram webhook checked with a secret header | Security |
| NFR-SEC-INPUT | All input validated; parameterized SQL only; uploads limited by type and size and virus-scanned | Security, Unit |
| NFR-SEC-RATE | Rate limits per user, IP and action as in API §6.5 | Integration |

### 3.4 NFR-AVAIL (Availability)

| REQ-ID | Requirement | Measurement |
|---|---|---|
| NFR-AVAIL-01 | 99.5% monthly availability during school hours (6:00–18:00 Asia/Phnom_Penh) | Ops |
| NFR-AVAIL-02 | RTO ≤ 4 hours for the pilot (target 1 hour at national scale) | Ops (restore drill) |
| NFR-AVAIL-03 | RPO ≤ 5 minutes | Ops |
| NFR-AVAIL-04 | If Redis, the read replica, Telegram or AI is down, login, attendance and scores keep working | Integration, Ops |

### 3.5 NFR-USE (Usability)

| REQ-ID | Requirement | Verification |
|---|---|---|
| NFR-USE-01 | Khmer first, English optional; every error has a Khmer and English message from the catalog (API Appendix A) | Review, E2E |
| NFR-USE-05 | In Khmer, numbers (scores, ranks, dates, counts) are **shown with Khmer digits ០–៩** on screens, report books (web / PDF), Telegram and error messages; English uses 0–9. Input fields accept both ០–៩ and 0–9. The API and database always use plain numbers; conversion happens only when displaying | Unit, E2E |
| NFR-USE-02 | A teacher can take attendance for one class in **under 1 minute** | E2E (timed with pilot teachers) |
| NFR-USE-03 | Teacher screens are phone-first, with large touch targets | Review (usability test) |
| NFR-USE-04 | Modern, consistent, responsive interface built from shadcn/ui components with Tailwind CSS, light and dark mode | Review |

### 3.6 NFR-COMPAT (Compatibility)

| REQ-ID | Requirement | Verification |
|---|---|---|
| NFR-COMPAT-01 | Works on low-end Android phones (Chrome) and the latest two versions of Chrome, Edge, Firefox and Safari | E2E (device matrix) |
| NFR-COMPAT-02 | Usable on slow 3G / 4G; API responses compressed; pages served through a CDN | Load, Review |
| NFR-COMPAT-03 | Telegram bot works in the official Telegram apps (Android, iOS, desktop) | E2E |

### 3.7 NFR-OPS (Operations)

| REQ-ID | Requirement | Verification |
|---|---|---|
| NFR-OPS-AUDIT | Audit log kept **5 years** (2 years online, then archive), append-only | Ops, Review |
| NFR-OPS-BACKUP | Daily full backup + continuous log backup; restore tested at least once per quarter | Ops |
| NFR-OPS-MON | Structured JSON logs with request ID, metrics per endpoint, tracing (OpenTelemetry), alerts to a Telegram ops group and email | Ops |
| NFR-OPS-RET | Data kept and deleted according to the data lifecycle table (BUSINESS-REQUIREMENTS §4), all rows PM confirmed. Guardian contact data (name, phone, Telegram link) is deleted automatically **1 year after** the guardian's last linked student leaves the system | Review, Integration (deletion job) |
| NFR-OPS-DOC | OpenAPI 3 documentation generated from the code and matching API_REQUIREMENTS.md | Review |
| NFR-OPS-MAINT | Planned maintenance only in the window **Saturday 22:00 – Sunday 04:00** (Asia/Phnom_Penh), never during report-book week (PM confirmed) | Ops |

---

## 4. Constraints

| REQ-ID | Constraint | Basis |
|---|---|---|
| CONST-TECH-01 | Backend: **Spring Boot 4, Java 25** (latest stable, LTS), in `src/backend`. Changed from Spring Boot 3 / Java 21 on 2026-12-03 because Spring Boot 3.x free security support ends before the build starts | PM decision · [ADR-001](../design/adr/ADR-001-tech-stack.md) |
| CONST-TECH-02 | Frontend: Next.js + shadcn/ui + Tailwind CSS (latest stable versions), in `src/frontend` | PM decision |
| CONST-TECH-03 | Data: PostgreSQL; cache / queue / locks: Redis | PM decision |
| CONST-TECH-04 | Backend unit tests use the **H2 in-memory database**; PostgreSQL-only features (partitions, RLS, pg_trgm, special indexes, migrations) are tested on real PostgreSQL (PM approved at G2, 2026-12-03); since 2026-12-03 on a local test database `sms_test` — no Docker / Testcontainers (PM) | PM decision, TEST-PLAN §2 |
| CONST-TECH-05 | No SMS; messaging only by Telegram and in-app | PM decision (BR-058) |
| CONST-DATA-01 | School rules (subjects, max scores, coefficients, mention bands, calendar, tie rule) are data, not code | BR-030, DB §1 |
| CONST-LEGAL-01 | The system **must follow Cambodian personal data protection rules** (confirmed by the PM, 2026-12-03). The exact obligations (consent, retention, breach notice, data location) are listed in the security ADR in Skill 03, before G2 | Proposal §12, PM decision |
| CONST-LEGAL-02 | A data agreement with each school is required before the pilot starts; its details are `[On hold]` (PM, 2026-12-03) | Proposal §8, RISK-011, AMB-011 |
| CONST-LEGAL-03 | All schools' data is stored on the project's **central server in a data center in Cambodia** (decided 2026-12-03, AMB-006). Infrastructure must stay portable (no lock-in to one provider) | AMB-006, AMB-011, [ADR-002](../design/adr/ADR-002-hosting.md) |
| CONST-PLAN-01 | Phase 1: pilot in 1–3 schools, about 6 months, team of 4–6 | Proposal §8 |

---

## 5. Use Cases (summary)

| UC-ID | Scenario | Primary user | Related FR |
|---|---|---|---|
| [UC-001](use-cases/UC-001.md) | Log in and manage account | All users | FR-AUTH-001..009 |
| [UC-002](use-cases/UC-002.md) | Set up a school (onboarding, users, calendar, curriculum) | Super admin, director | FR-ADM-001..008 |
| [UC-003](use-cases/UC-003.md) | Manage students and classes (import, enroll, promote) | School admin, director | FR-STU-001..008, FR-CLS-001..006 |
| [UC-004](use-cases/UC-004.md) | Take daily attendance | Teacher | FR-ATT-001..007 |
| [UC-005](use-cases/UC-005.md) | Scores → lock → ranking → report book | Teacher, director | FR-SCO-001..005, FR-RES-001..006 |
| [UC-006](use-cases/UC-006.md) | Parent follows their child (Telegram + web) | Parent, student | FR-PAR-001..005 |
| [UC-007](use-cases/UC-007.md) | Transfer a student with history | Directors / school admins | FR-TRF-001..005 |
| [UC-008](use-cases/UC-008.md) | View dashboards and district reports | Director, officers | FR-RPT-001..005 |
| [UC-009](use-cases/UC-009.md) | Post an announcement | Director, officers | FR-COM-001..003 |
| [UC-010](use-cases/UC-010.md) | Operate and audit the system | Super admin, operator | FR-OPS-001..003 |
| [UC-011](use-cases/UC-011.md) | AI assistance (Phase 2) | Teacher, parent | FR-AI-001..003 |

NFR and constraint mappings to use cases are in [requirements-matrix.csv](requirements-matrix.csv).

---

## 6. AMBIGUOUS / On-Hold Items

| ID | Item | Options | PM answer | Status |
|---|---|---|---|---|
| AMB-001 | Attendance correction window | Same day / 3 days / 7 days | 3 days | RESOLVED |
| AMB-002 | Who locks test periods | Per school / system-wide | Per school (director) | RESOLVED |
| AMB-003 | Rank ties | 1,2,2,4 / 1,2,2,3 / tie-break | 1,2,2,4 (setting) | RESOLVED |
| AMB-004 | Student logins | Upper secondary / 7–12 / none | Upper secondary | RESOLVED |
| AMB-005 | Office reports in pilot | District Should / all Must / school only | District Should | RESOLVED |
| AMB-006 | Hosting location | Singapore cloud / Cambodia DC / later | **Data center in Cambodia** (decided in Skill 03) | RESOLVED |
| AMB-007 | Audit log retention | 5 y / 3 y / permanent | 5 years | RESOLVED |
| AMB-008 | Digits in Khmer UI | Western / Khmer / user setting | **Khmer ០–៩** (changed from Western by PM) | RESOLVED |
| AMB-009 | Student without official ID | Temporary ID / block / not needed | Temporary ID `TMP-…` (FR-STU-008) | RESOLVED |
| AMB-010 | Provincial officer and schools | View only / view and edit | View only | RESOLVED |
| AMB-011 | Data agreement and storage | Later / remove / redo · central / school servers | Agreement details on hold until before the pilot; data on the central server | RESOLVED (details ON HOLD) |

School-rule questions for the pilot schools (max scores, mentions, averaging formula, calendar, attendance per day or session, student ID format, transfer letter, certificates, district forms) are tracked as `EXT-*` in [questions-log.md](questions-log.md). They do not block G1, because CONST-DATA-01 keeps them as settings.

---

## 7. Change History

| Date | Version | Change | Author |
|---|---|---|---|
| 2026-12-03 | 1.0 | First version from Skill 02 (8 PM decisions) | [PM name] / Claude |
| 2026-12-03 | 1.1 | PM confirmations: Khmer digits ០–៩; data protection rules; official student ID + temporary ID (FR-STU-008); transfer letter number; attendance per day; 3-day correction rule; curriculum as data; averaging formula; ranking ties; mention bands rule; exam results and EMIS optional; provincial officers view only; central server; maintenance window Sat 22:00–Sun 04:00 | [PM name] / Claude |

---

**G1 Approval (Analysis Gate)**

| Date | Approver | Comment | Status |
|---|---|---|---|
| 2026-12-03 | PM | 126 requirements, 11 use cases, 0 orphans. Open: AMB-006 hosting (Skill 03, before G2); school-rule values EXT-001/002/003/004/009/010/011/013 tracked per sprint; data agreement details before the pilot | **APPROVED** |
