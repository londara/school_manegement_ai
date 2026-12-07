# Project Proposal — School Management System (Cambodian Public Schools)

> **Version**: 1.0
> **Date**: 2026-12-03
> **Author**: [PM name]
> **Approver**: [PM name], Project Manager (approves gates G1, G2, G3)
> **Owner**: [PM name]: independent, self-built product (not commissioned by MoEYS or any government body)
> **Target users**: Cambodian public schools (grades 1–12) and their district / provincial education offices
> **Status**: APPROVED (2026-12-03)
> **Harness step**: Skill 01 (project planning) · next: Skill 02 (requirements)
> **Supersedes**: [PROPOSAL.md](../plans/PROPOSAL.md) (early generic draft; kept for history)
> **Related**: [DATABASE_DESIGN.md](../plans/DATABASE_DESIGN.md) · [API_REQUIREMENTS.md](../plans/API_REQUIREMENTS.md) · [BUSINESS-REQUIREMENTS.md](BUSINESS-REQUIREMENTS.md)

Items marked ⚠️ must be confirmed with a pilot school or from official MoEYS documents. Items marked `[On hold]` were deliberately left open during planning.

---

## 1. One-Line Definition

> A national web and Telegram platform that lets Cambodian public schools (grades 1–12) record attendance, scores and student history in one place, gives parents same-day information, and gives district, provincial and national offices accurate statistics without paper reports.

## 2. Business Background / Problem

### 2.1 Why Now

- Cambodian public schools still keep attendance registers, score sheets and monthly report books (សៀវភៅតាមដាន) mainly on **paper and separate Excel files**.
- District and provincial offices build statistics (enrollment, repeaters, dropouts, by gender) by **collecting paper or Excel forms from each school**. This is slow, and numbers are hard to check.
- Most teachers and parents now have smartphones, and **Telegram is widely used**. A system can therefore reach parents directly, at low cost.
- A national system needs a **single student record from Grade 1 to Grade 12**, so that dropouts, transfers and completion rates can be followed across levels and schools.

### 2.2 Problems to Solve

| # | Problem today | Result if not solved |
|---|---|---|
| P1 | Attendance is on paper; absence lists take days to compile | Parents are not told the same day; dropout risk is noticed late |
| P2 | Each teacher keeps scores in their own sheet; averages and ranks are calculated by hand | Report books take days to weeks and contain errors |
| P3 | Parents see results only on the report book or at meetings | Parents cannot support their child in time |
| P4 | Student records are scattered and not backed up; a student who changes school starts over | Lost history, duplicate records, no national tracking |
| P5 | District / provincial reports are compiled by hand from every school | Slow, late and unreliable statistics for planning |

### 2.3 Core Value

- **Teachers** spend less time on paperwork: attendance in under a minute per class, ranks and report books calculated automatically.
- **Parents** know about absences and results the same day, on Telegram.
- **District and provincial education offices** get accurate, up-to-date statistics, built on one lifelong record per student.

## 3. Users / Personas

| Type | Persona | Main use |
|---|---|---|
| Primary | **Teacher**: subject or homeroom teacher, uses a mid-range Android phone, often on 3G/4G | Takes attendance each morning, enters monthly and semester scores, writes report book comments |
| Primary | **School director / school admin staff** | Manages students, classes, teachers; locks periods; publishes results; prints report books; handles transfers |
| Primary | **Parent / guardian**: uses Telegram daily, may not use a web browser much | Gets absence alerts, sees attendance and report books for own children |
| Secondary | **District / provincial officer** | Checks school statistics, enrollment, dropouts; publishes announcements |
| Secondary | **Ministry officer** | National dashboards; sets curriculum rules (subjects, max scores, mention bands) |
| Secondary | **Student** (optional, mainly upper secondary) | Sees own results and attendance |
| Operations | **Super admin / system operator** | Reference data, roles, calendar, monitoring, backups, support |

Full role and permission list: [DATABASE_DESIGN.md §4.4](../plans/DATABASE_DESIGN.md) and [API_REQUIREMENTS.md §4](../plans/API_REQUIREMENTS.md).

## 4. Core Scenarios (MVP Scope)

| # | Scenario | User | Expected result |
|---|---|---|---|
| 1 | **Morning attendance:** the teacher opens "Today", picks the class, marks only absent / late students, saves | Teacher | Attendance saved in < 1 minute per class; parents of absent students get a Telegram message the same morning; the director sees which classes have not taken attendance |
| 2 | **Scores → ranking → report book:** teachers enter monthly scores per subject; the director locks the period, calculates and publishes results | Teacher, director | Averages, ranks (e.g. 3 / 45) and mentions are calculated automatically; report books are ready (web and PDF) in < 1 day instead of days or weeks |
| 3 | **Parent follows their child:** the parent links Telegram with a code from the school, then receives alerts and opens the report book | Parent | The parent sees attendance and published results for their own children only, the same day they are published |
| 4 | **District statistics:** the officer opens the district dashboard | District officer | Enrollment, repeaters and dropouts by school, grade and gender, updated nightly, with no paper forms |
| 5 | **Transfer with history:** a student moves school (or from grade 6 to 7); the new school accepts the transfer | Directors of both schools | The same student record continues; the new school sees the full history; no duplicate is created |

**Phase 1 scope (pilot):** scenarios 1–5, as well as:
- login and roles
- student, class and staff records
- Excel import
- announcements
- school dashboards

**Phase 2 (AI):**
- at-risk student alerts
- report book comment suggestions
- a parent chatbot

**Later phases:**
- scholarships
- timetable
- certificate verification
- mobile app

**Not planned:** SMS. All messages go through Telegram and in-app notifications. Users without Telegram use the web app, and the school admin resets their password.

Endpoint list with phases: [API_REQUIREMENTS.md §9](../plans/API_REQUIREMENTS.md).

## 5. Screens / Menus

### 5.1 Menu Tree (role-based)

Each role sees only its own menu. The teacher menu is designed **phone-first**.

```
School Management System
│
├─ Teacher (phone-first)
│  ├─ Today: my classes
│  ├─ Attendance
│  ├─ Scores
│  ├─ My homeroom class (students, report book comments)
│  └─ Announcements
│
├─ School director / school admin
│  ├─ Dashboard
│  ├─ Students (list, import, guardians, history, transfers)
│  ├─ Classes (enrollment, teaching assignments, year-end promotion)
│  ├─ Staff
│  ├─ Attendance (daily status by class)
│  ├─ Scores & results (progress, lock, calculate, publish)
│  ├─ Report books (web, PDF)
│  ├─ Announcements
│  └─ Settings (users, academic calendar)
│
├─ District / province / ministry officer
│  ├─ Dashboard
│  ├─ Schools
│  ├─ Reports (enrollment, repeaters, dropouts)
│  └─ Announcements
│
├─ Parent (web + Telegram bot)
│  ├─ My children
│  ├─ Attendance
│  ├─ Report book
│  └─ Announcements
│
└─ Super admin
   ├─ Curriculum & mention rules
   ├─ Academic years
   ├─ Locations, roles & permissions
   └─ Audit log
```

### 5.2 Screen Designs / Wireframes

`[On hold]`: to be made after requirements (Skill 02). Requirements for the screens:
- Khmer first, English optional.
- Usable on low-end Android phones and slow connections.
- Large touch targets on the attendance and score screens.

## 6. External System Integrations

| # | System | Protocol | Direction | Notes |
|---|---|---|---|---|
| 1 | **Telegram Bot API** | HTTPS (webhook + Bot API) | Both ways | Parent linking, absence alerts, results ready, announcements. Rate limit ~30 messages/s per bot → sent through a queue |
| 2 | National gazetteer (provinces, districts, communes) | File import (Excel / CSV) | Receive | One-time load, updated when boundaries change |
| 3 | MoEYS EMIS school codes | File import | Receive | **Optional** (PM confirmed 2026-12-03). `emis_code` for each school, only if publicly available or provided by the school |
| 4 | National exam results (Grade 9 / Grade 12) | File import / manual entry | Receive | **Optional** (PM confirmed 2026-12-03). Yearly, entered by the school from official published results (no direct MoEYS connection) |
| 5 | Existing school Excel files | Excel upload (template) | Receive | Students, guardians, staff, past years; per school |
| 6 | AI provider (Claude API) | HTTPS REST | Send | **Phase 2 only.** Minimum data, no names where possible |
| 7 | Object storage | S3-compatible API | Both ways | Report book PDFs, imports, student photos |

## 7. Non-Functional Requirements (Baseline)

| Area | Requirement | Unit |
|---|---|---|
| Performance | Cached reads p95 ≤ 50 ms · normal reads p95 ≤ 200 ms · writes p95 ≤ 300 ms | ms |
| Scalability | Design and load test for **10,000+ schools, ~7M accounts, up to 1M users online at once** (~35,000 requests/s) and 100,000 teachers taking attendance 7:00–8:00 | users, req/s |
| Availability | 99.5% monthly during school hours (6:00–18:00) | uptime % |
| Security | Role- and scope-based access, three layers (permission, scope, database row-level security). HTTPS only. Hashed passwords and tokens. Lockout after 5 wrong passwords | — |
| Privacy | Children's personal data; sensitive fields (ethnicity, disability, ID Poor) need a separate permission and are never cached or logged | — |
| Audit | Every change to students, enrollments, scores, results and roles is logged with before / after values | retention ⚠️ |
| Recovery | Daily full backup + continuous log backup; RPO 5 min, RTO 4 h (pilot) | min / h |
| Usability | Khmer first; works on low-end Android over 3G/4G; attendance for one class in < 1 minute | — |

Detailed targets: [API_REQUIREMENTS.md §6, §10, §11](../plans/API_REQUIREMENTS.md) and [DATABASE_DESIGN.md §8](../plans/DATABASE_DESIGN.md).

## 8. Constraints

| Type | Detail |
|---|---|
| Schedule | **Phase 1 (pilot) in about 6 months** from kickoff (plan in §8.1) |
| Budget | `[On hold]`: self-funded by the owner; amount estimated in the development plan (Skill 03) |
| Team | About 4–6 people: PM, 2 backend developers (Spring Boot), 2 frontend developers (Next.js), 1 QA, supported by the harness AI agents |
| Technology | Spring Boot 4 (Java 25), Next.js + shadcn/ui + Tailwind CSS (latest stable versions), PostgreSQL, Redis (final decision recorded in ADR-001, Skill 03) |
| Code location | `src/backend` and `src/frontend` in this repository |
| Data | All schools' data is stored on the project's **central server** (location decided in Skill 03). Data use follows Cambodian personal data law; the **data agreement with each school** is written before the pilot starts (details `[On hold]`) |
| Rules | Max scores, coefficients, mention bands, calendar and ranking rules follow the official MoEYS curriculum, collected from published documents and pilot schools (open questions in [DATABASE_DESIGN.md §10](../plans/DATABASE_DESIGN.md)) |

### 8.1 Phase 1 Timeline (~26 weeks)

| Weeks | Work | Harness step | Gate |
|---|---|---|---|
| 1–2 | Requirements specification; collect official rules and sample documents from pilot schools (score sheet, report book, registers, district forms) | Skill 02 | **G1** |
| 3–4 | Development plan, architecture, ADR-001 (stack), security ADR, test plan | Skill 03 | **G2** |
| 5–6 | Sprint 1: project skeleton, login, roles, reference data, schools, users | Skill 04 | |
| 7–8 | Sprint 2: staff, students, guardians, classes, enrollment, Excel import | Skill 04 | |
| 9–10 | Sprint 3: attendance (web), director daily status | Skill 04 | |
| 11–12 | Sprint 4: scores, period lock, ranking, results | Skill 04 | |
| 13–14 | Sprint 5: report books (web + PDF), publishing, parent screens | Skill 04 | |
| 15–16 | Sprint 6: Telegram bot, notifications, announcements | Skill 04 | |
| 17–18 | Sprint 7: dashboards, district reports, transfers, student history | Skill 04 | |
| 19–21 | Quality review, security audit, **load test at 10,000-school scale**, fixes | Skill 05 | **G3** |
| 22–23 | Training at pilot schools, data import, launch | Skill 06 | |
| 24–26 | Pilot support, fixes, start KPI measurement, deliverables | Skill 06 | |

## 9. Success Measures (KPIs)

Measured at the pilot schools **within 3 months of launch**.

| KPI | Target | How measured |
|---|---|---|
| Teachers taking attendance in the system | **≥ 90%** of school days, per class | `attendance_sessions` vs. school days × classes |
| Parents linked | **≥ 70%** of students have at least one guardian linked (Telegram or web) | `student_guardians` → `users.telegram_chat_id` / last login |
| Report book time | **< 1 day** from period lock to published results (was days or weeks) | Time between period lock and `student_results.published_at` |
| District report time | **< 1 hour** to produce the enrollment / dropout report (was days) | Measured with the district office |
| Performance | p95 response **< 300 ms** in normal use | API metrics (Prometheus) |
| Availability | **≥ 99.5%** during school hours | Uptime monitoring |
| Teacher time saved | `[On hold]`: baseline measured before launch | Short survey before and after |

## 10. Assumptions and Risks

### Assumptions

- Pilot schools agree to take part and share the official rules they use (max scores, mentions, calendar, ranking) and sample documents ⚠️.
- Public schools may use an independent system for their student records with the school director's agreement ⚠️ (check whether district office permission is also needed).
- Pilot schools have at least basic mobile internet, and most teachers have a smartphone.
- Most parents use Telegram; those who do not use the web app with a login from the school (no SMS).
- Khmer Unicode fonts work on teachers' and parents' devices.
- Hosting in an approved location is available ⚠️.
- One pilot school per level (primary, lower secondary, upper secondary) is willing to take part.

### Risks (details in Skill 03 `risk-register.md`)

| ID | Risk | Impact | Probability | Mitigation |
|---|---|---|---|---|
| RISK-001 | Official rules (max scores, mentions, ranking ties, averaging) are not confirmed in time | H | M | Rules are stored as data, not code; collect answers in weeks 1–2; use sample score sheets |
| RISK-002 | Weak internet at schools during attendance | M | M | Small requests; retries without duplicates (idempotency); attendance can be entered later the same day |
| RISK-003 | Teachers find the system hard to use | H | M | Phone-first teacher menu; hands-on training; short Khmer user guide |
| RISK-004 | Existing school data is messy or incomplete | M | H | Excel templates with row-by-row error reports; import early |
| RISK-005 | Leak of children's personal data | H | L | Three-layer access control, sensitive-field permission, audit log, security review (Skill 05) |
| RISK-006 | Hosting / data-location rules unclear | H | M | Check Cambodian data rules (legal advice) before G2; keep infrastructure portable |
| RISK-011 | Public schools may need permission from the district office or MoEYS to use a privately run system for student data | H | M | Talk to pilot school directors and the district office early; signed data agreement with each school; the school owns its data |
| RISK-007 | Telegram limits or outage delay messages | M | M | Queue with priorities; web access always available |
| RISK-008 | Scope grows during the pilot | M | H | Fixed Phase 1 scope; new requests go to the backlog for later phases |
| RISK-009 | Small team; key-person dependency | M | M | Code reviews, documentation, harness agents for tests and reviews |
| RISK-010 | One person approves every gate, so no independent review | M | M | Quality review, security audit and Claude ↔ Codex cross-check in Skill 05; demo to pilot school directors before G3 |

## 11. Technology Stack (preference; final decision in ADR-001)

| Area | Choice |
|---|---|
| Language / runtime | Java 25 (backend), TypeScript (frontend) |
| Backend framework | Spring Boot 4 (Java 25), Spring Security, Spring Data JPA + SQL for heavy queries, Flyway |
| Frontend | Next.js (App Router) + **shadcn/ui** components + **Tailwind CSS**, latest stable versions; modern, responsive web-app design (light / dark); Khmer / English |
| Database | PostgreSQL (partitioned large tables, read replica, PgBouncer) |
| Cache / queue | Redis (cache, rate limits, locks, job queue) |
| Messaging | Telegram Bot API (through a queue) |
| Files | S3-compatible object storage |
| Deployment | Docker; Kubernetes for district / national scale |
| CI/CD | `[On hold]` (e.g. GitHub Actions) |
| Monitoring | Prometheus, Grafana, OpenTelemetry, structured logs |

## 12. Approvals / Governance

### Approval Gates

The PM controls the whole development process and approves every gate.

| Gate | When | Approver |
|---|---|---|
| G1 Analysis | Skill 02 done (requirements specification) | PM |
| G2 Design | Skill 03 done (development plan, architecture, ADRs) | PM |
| G3 Release | Skill 05 done (quality review, security audit, load test) | PM |

### Regular Reporting

| Frequency | Audience | Format |
|---|---|---|
| Weekly | PM | md (sprint status) |
| End of each sprint | PM (+ pilot school directors, as the PM decides) | Demo + md |
| Monthly | Pilot school directors (as the PM decides) | Summary (pptx / pdf) |

### Regulatory / Security Check (Skill 01 §6)

| Item | Applies | Note |
|---|---|---|
| Personal data (PII) | **Yes** | Children's data, phone numbers, sensitive fields (ethnicity, disability, ID Poor) |
| Financial transactions | No | Only scholarship amounts (recorded, not paid); scores and averages still use exact decimal types |
| Regulation | **Yes** | Must follow Cambodian personal data protection rules (PM confirmed 2026-12-03; obligations listed in the Skill 03 security ADR); data agreement with each school |
| Audit log retention | **Yes** | Retention period ⚠️ (proposed: at least 5 years for score and student changes) |
| PCI-DSS / payment certification | No | No card payments |

→ Personal data applies, so **Skill 03 must include a separate security ADR**.

---

## Appendix A. Glossary

| Term | Meaning |
|---|---|
| MoEYS | Ministry of Education, Youth and Sport (ក្រសួងអប់រំ យុវជន និងកីឡា) |
| EMIS | MoEYS Education Management Information System; source of school codes |
| Report book (សៀវភៅតាមដាន) | Monthly / semester record of a student's scores, rank, mention and absences |
| Mention (និទ្ទេស) | Grade band for an average (e.g. ល្អប្រសើរ, ល្អ, មធ្យម) with a letter A–F |
| Coefficient | Weight of a subject in the average |
| Class rank (ចំណាត់ថ្នាក់) | Position of a student in the class, e.g. 3 / 45 |
| Homeroom teacher (គ្រូបន្ទុកថ្នាក់) | Teacher responsible for a class |
| Track | Upper-secondary stream: science or social science |
| ID Poor | Government identification of poor households (levels 1 and 2) |
| Bac II | Grade 12 national exam |
| Enrollment | A student in one class for one academic year |
| Pilot | First release in 1–3 schools before wider rollout |
| G1 / G2 / G3 | Harness approval gates: analysis, design, release |

## Appendix B. References

- [DATABASE_DESIGN.md](../plans/DATABASE_DESIGN.md): data model, scaling design, open questions (§10)
- [API_REQUIREMENTS.md](../plans/API_REQUIREMENTS.md): REST API, performance, caching, security, error messages
- [BUSINESS-REQUIREMENTS.md](BUSINESS-REQUIREMENTS.md): business rules, roles, data lifecycle, operations
- [PROPOSAL.md](../plans/PROPOSAL.md): earlier generic proposal (superseded)
- To collect: official score sheet per level, monthly report book, attendance register, district report forms, transfer letter, certificate samples ⚠️

---

**Approval History**

| Date | Approver | Comment | Status |
|---|---|---|---|
| 2026-12-03 | [PM name] | Draft created from Skill 01 dialogue | DRAFT |
| 2026-12-03 | [PM name] | Approved after updates: own product (not MoEYS), shadcn/ui + Tailwind CSS frontend, no SMS. Open ⚠️ items carried into Skill 02 | APPROVED |
