# Business Requirements — School Management System (Cambodian Public Schools)

> **Version**: 1.0
> **Date**: 2026-12-03
> **Previous document**: [PROJECT-PROPOSAL.md](PROJECT-PROPOSAL.md)
> **Status**: APPROVED (2026-12-03)
> **Approver**: [PM name], Project Manager

Items marked ⚠️ must be confirmed with a pilot school or from official MoEYS documents ([DATABASE_DESIGN.md §10](../plans/DATABASE_DESIGN.md)).

---

## 1. Overview

This document lists the requirements from the **business point of view**: what the schools and offices need and which rules the system must follow. The technical details are worked out in the requirements specification (Skill 02). The data and API details are in [DATABASE_DESIGN.md](../plans/DATABASE_DESIGN.md) and [API_REQUIREMENTS.md](../plans/API_REQUIREMENTS.md).

Each business rule has an ID (`BR-xxx`). Skill 02 traces every rule to requirements (REQ-IDs), endpoints (`API-xxx`), code and tests.

## 2. Business Areas

| Area | Description | Owner |
|---|---|---|
| School & location management | Schools, levels taught, provinces / districts / communes | Super admin (system operator) |
| Users & access | Accounts, roles, scopes (school / district / province), login, lockout | School director (school level), super admin (system) |
| Staff | Teachers and staff, which school and position, transfer history | School director |
| Students & guardians | One lifelong student record, guardians, sensitive data | School admin staff |
| Academic calendar & curriculum | Academic years, semesters, test periods; subjects, max scores, coefficients, mention bands | Super admin (rules, following the official MoEYS curriculum), school director (calendar use) |
| Classes & enrollment | Classes per year, enrollment, teaching assignments, year-end promotion | School director / school admin |
| Attendance | Daily attendance by class and session, absence alerts | Teachers, school director |
| Scores & results | Score entry, period lock, averages, ranks, mentions, report books | Teachers (entry), school director (approval) |
| Transfers & history | Moves between schools, level changes, certificates, past years | School directors (sending and receiving) |
| Communication | Announcements, Telegram notifications | School, district, province, ministry |
| Reporting | School dashboards; district / provincial / national statistics | District / provincial / ministry officers |
| AI support (Phase 2) | At-risk alerts, comment suggestions, parent assistant | Teachers, parents (decisions by people) |

## 3. Business Rules

**Priority:** Must = required for the pilot · Should = strongly wanted in the pilot · Could = later phase.

### 3.1 Students and Enrollment

| BR-ID | Rule | Source | Priority |
|---|---|---|---|
| BR-001 | Each student has **one record for life**, identified by the **official student ID** (stored as `student_code`). It stays the same from Grade 1 to Grade 12 and across schools (PM confirmed 2026-12-03) | DB design §1, §10 Q9, PM decision | Must |
| BR-002 | A student can be **ACTIVE in only one class** at a time | DB design §4.8 | Must |
| BR-003 | Before creating a student, the system warns if a student with the same name and date of birth already exists | API `API-STU-04` | Must |
| BR-004 | A student who leaves (dropout) must have a **leave date and reason** | DB design §4.8 | Must |
| BR-005 | Each student can have **only one main contact** guardian | DB design §4.5 | Must |
| BR-006 | Past years are **never overwritten**. Each year is a new enrollment | DB design §1 | Must |
| BR-007 | At year end, every enrollment gets a result (PROMOTED, REPEAT, GRADUATED) before next-year enrollments are created | DB design §4.8, `API-CLS-09` | Must |
| BR-008 | Years before the system (or at schools outside it) can be imported, so the history is complete from Grade 1 | DB design §4.13 | Should |
| BR-009 | A student without an official ID yet gets a **temporary ID** from the system (e.g. `TMP-000123`). Staff replace it with the official ID when it is known; the record, enrollments and history stay the same, and the change is audited | PM decision 2026-12-03 | Must |

### 3.2 Transfers

| BR-ID | Rule | Source | Priority |
|---|---|---|---|
| BR-010 | A mid-year transfer ends the old enrollment (`TRANSFERRED_OUT`) and creates a new ACTIVE one at the receiving school | DB design §4.8 | Must |
| BR-011 | The receiving school finds the **same student record** by code. Transfers never create a duplicate student | DB design §4.13 | Must |
| BR-012 | A transfer must be **accepted by the receiving school** (director or admin). Rejection needs a reason | DB design §4.13, `API-TRF-03/04` | Must |
| BR-013 | A student can have only **one transfer waiting** for approval at a time | API Appendix A.11 | Must |
| BR-014 | The official transfer letter number is **recorded on every transfer** (free text, no fixed format) (PM confirmed 2026-12-03) | DB design §10 Q10, PM decision | Should |

### 3.3 Attendance

| BR-ID | Rule | Source | Priority |
|---|---|---|---|
| BR-020 | Attendance is taken **once per class per day** (not per morning / afternoon session) (PM confirmed 2026-12-03) | DB design §4.9, §10 Q7, PM decision | Must |
| BR-021 | Only **absent and late** students are recorded. A student with no record in a taken session was present | DB design §4.9 | Must |
| BR-022 | Absence types: late, absent with permission (ច្បាប់), absent without permission | DB design §4.9 | Must |
| BR-023 | A teacher can take attendance only for **classes assigned to them** (homeroom or subject) | API §4.1 | Must |
| BR-024 | Attendance cannot be taken for a **future date** or outside the academic year | API Appendix A.8 | Must |
| BR-025 | A teacher can enter or **change attendance for today and up to 3 days back**; older dates can be changed only by the director. Every **correction** of already-saved attendance is audited (who, when, before / after); the first entry is not (PM confirmed 2026-12-03, AMB-001) | API §13 Q2, PM decision | Must |
| BR-026 | A student counts only on dates when they were enrolled in the class (between enrollment and leave date) | Review of DB design | Must |
| BR-027 | Parents of an absent student are notified on **Telegram the same day** | Proposal §2, API §9.17 | Should |

### 3.4 Scores, Results and Report Books

| BR-ID | Rule | Source | Priority |
|---|---|---|---|
| BR-030 | Subjects, max scores and coefficients are **set per academic year, grade and track as data** (settings), not in code (PM confirmed 2026-12-03). The actual values are entered by the super admin from official score sheets (EXT-001) | DB design §4.7, PM decision | Must |
| BR-031 | A score must be **between 0 and the subject's max score** for the class's grade and track | DB design §4.10 | Must |
| BR-032 | Scores can be entered only for subjects in the **class's curriculum**, and only by the **assigned teacher** | DB design §4.10, API §4.1 | Must |
| BR-033 | A student absent from a test is marked absent (no score). A student cannot have both a score and an absent mark | API Appendix A.9 | Must |
| BR-034 | Once a test period is **locked**, scores cannot change. Unlocking needs the director and a reason, and is audited | DB design §4.6, `API-CAL-06/07` | Must |
| BR-035 | Averages use the subject **coefficients**. **Semester average** = (average of that semester's monthly tests + semester exam average) ÷ 2. **Yearly average** = (Semester 1 + Semester 2) ÷ 2. The weights are stored as settings (PM confirmed 2026-12-03) | DB design §10 Q5, PM decision | Must |
| BR-036 | **Class rank** is calculated when results are calculated and stored ("rank 3 / 45"); it does not change after publishing unless results are republished. **Ties get the same rank and the next rank is skipped** (1, 2, 2, 4); the tie rule is a setting (PM confirmed 2026-12-03, AMB-003) | DB design §4.10, §10 Q6, PM decision | Must |
| BR-037 | The **mention** comes from the average as a percentage and the level's mention bands. **Bands must cover 0–100% with no gaps or overlaps**; the system rejects bands that do not (PM confirmed 2026-12-03). The band values per level are entered from official documents (EXT-002) | DB design §4.7, PM decision | Must |
| BR-038 | Results can be published only after they are calculated and all subjects have scores (or a confirmed exception) | API Appendix A.10 | Must |
| BR-039 | **Parents and students see results only after they are published** | DB design §4.10 | Must |
| BR-040 | Homeroom teachers may write a comment per student until results are published | `API-RES-07` | Should |
| BR-041 | Grade 9 and Grade 12 national exam results are **entered or imported by the school from the official published results** and linked to the student (no direct connection to MoEYS) (PM confirmed 2026-12-03) | DB design §4.10, PM decision | Should |

### 3.5 Access and Security

| BR-ID | Rule | Source | Priority |
|---|---|---|---|
| BR-050 | Every role has a **scope**: school, district, province or nationwide. The scope must match the role (e.g. a teacher always has a school) | DB design §4.4, API `API-USR-05` | Must |
| BR-051 | A **parent sees only their own children**; a student sees only their own data | Proposal §4.1 | Must |
| BR-052 | A user cannot give a role higher than their own | API Appendix A.4 | Must |
| BR-053 | Sensitive fields (ethnicity, disability, ID Poor) are visible only with a special permission | API SEC-06 | Must |
| BR-054 | New accounts get a **temporary password** that must be changed at first login | DB design §4.4 | Must |
| BR-055 | **5 wrong passwords → account locked for 15 minutes** | DB design §4.4 | Must |
| BR-056 | Every change to students, enrollments, scores, results, transfers and roles is **recorded in the audit log** (who, when, before / after) | DB design §4.14 | Must |
| BR-057 | Passwords are never sent by Telegram or email | DB design §4.4 | Must |
| BR-058 | **No SMS.** Password reset codes go by Telegram only. Users without Telegram get a new temporary password from their school admin | PM decision 2026-12-03 | Must |

### 3.6 Reporting and Communication

| BR-ID | Rule | Source | Priority |
|---|---|---|---|
| BR-060 | District / provincial reports count students per school, year and grade: total / female, repeaters, dropouts, ID Poor, disability | DB design §6 | Must |
| BR-061 | Transferred-out students are **not counted twice** in reports | DB design §6 | Must |
| BR-062 | Official report exports **follow the district office forms** (same columns, order and layout) (PM confirmed 2026-12-03). The form samples are collected from the district office (EXT-010) | DB design §10 Q8, PM decision | Should |
| BR-063 | Announcements can target all users, staff, parents or students, and a school or class. Officers can announce only inside their scope | DB design §4.12 | Should |
| BR-064 | Only **one academic year is current** at a time | DB design §4.6 | Must |

### 3.7 AI (Phase 2)

| BR-ID | Rule | Source | Priority |
|---|---|---|---|
| BR-070 | **AI only suggests**; teachers and directors make every final decision | Proposal §4.3 | Could |
| BR-071 | The parent assistant answers only about the parent's own children | API §9.22 | Could |
| BR-072 | Only the minimum data is sent to the AI provider (no names where possible), and every AI call is logged | API §9.22 | Could |

## 4. Data Lifecycle

| Data | Created | Changed | Deleted / archived | Kept for |
|---|---|---|---|---|
| Student record | Enrollment or import | By school admin (audited) | Never deleted | **Permanently** (lifelong record, PM confirmed 2026-12-03) |
| Enrollments, results, national exam results | Enrollment / calculation / import | Until year end or publish (audited) | Archived after 5 years | Permanently (archive) (PM confirmed 2026-12-03) |
| Scores | Teacher entry | Until period locked | Archived after 5 years | Permanently (archive) (PM confirmed 2026-12-03) |
| Attendance | Teacher, daily | Within the correction window (BR-025) | Archived after 5 years | 5 years online + archive (PM confirmed 2026-12-03) |
| Guardian contact data | School admin / parent link | When it changes | **Deleted 1 year after** the guardian's last linked student leaves the system (the student's own record stays) | While a linked student is active + 1 year (PM confirmed 2026-12-03) |
| Staff records | School admin | When it changes | Never deleted (work history) | Permanently (PM confirmed 2026-12-03) |
| Audit log | Automatic | Never | Archived after 2 years online | **5 years** (AMB-007, PM confirmed 2026-12-03) |
| Login history | Automatic | Never | Deleted after 1 year | 1 year |
| Notifications (Telegram / in-app) | Automatic | Status only | Deleted after 1–2 years | 1–2 years |
| One-time codes, sessions | Automatic | Used / revoked | Deleted after expiry (+30 days) | ≤ 60 days |
| Uploaded import files, generated PDFs | Upload / job | Never | Deleted after 30 days (PDFs regenerated on demand) | 30 days |

## 5. Roles and Permissions

| Role | Permissions | Scope |
|---|---|---|
| Super admin | Everything: reference data, roles, permissions, academic years, audit | Whole system |
| Ministry officer | Curriculum rules; national dashboards and reports; announcements | Whole country |
| Provincial officer | Dashboards and reports; announcements; **view** school records (no create / edit; only the super admin manages schools) (PM confirmed 2026-12-03) | One province |
| District officer | Dashboards and reports; announcements | One district |
| School director | Users, staff, students, classes; lock periods; calculate and publish results; transfers; audit (own school) | One school |
| School admin staff | Users, staff, students, classes, transfers, attendance; announcements | One school |
| Teacher | Attendance and scores for assigned classes / subjects; homeroom comments; view own classes | One school, assigned classes |
| Parent / guardian | View attendance, published results, report books, announcements | Own children only |
| Student | View own attendance and published results | Own data only |

Detailed permission codes: [API_REQUIREMENTS.md §4.1](../plans/API_REQUIREMENTS.md).

## 6. External Interfaces (business view)

| External | Business use | Frequency | Service level |
|---|---|---|---|
| Telegram | Parent linking, absence alerts, results ready, announcements | Real time (queued) | Absence alerts sent the same day; results-ready messages within the day of publishing |
| National gazetteer | Provinces, districts, communes | One-time + when boundaries change | — |
| MoEYS EMIS (optional, PM confirmed 2026-12-03) | School codes, only if publicly available or provided by the school | One-time + yearly | — |
| Official exam results (optional, PM confirmed 2026-12-03) | Grade 9 / Grade 12 results, entered by schools (no direct MoEYS connection) | Yearly | Entered within 1 week of official release |
| District / provincial offices | Statistics and report forms | Nightly refresh, export on demand | Report ready in < 1 hour |
| AI provider (Phase 2) | Suggestions and parent assistant | On demand | System keeps working if AI is down |

## 7. Compliance and Regulation

| Regulation / rule | Applies | Requirement |
|---|---|---|
| Cambodian personal data protection rules | **Y** (PM confirmed 2026-12-03) | Lawful use of children's data; access control; correction and deletion rules |
| School data agreement | Y | A data agreement with each school is still required; its details (ownership, who may see the data, what happens if a school stops) are `[On hold]` and will be written before the pilot starts (PM, 2026-12-03). All schools' data is stored on the **project's central server**, not at the schools |
| Children's data protection | Y | Parents see only own children; sensitive fields need a special permission; no sensitive data in logs or caches |
| Security good practice (OWASP Top 10) | Y | Checked in Skill 05 security audit |
| Korean financial / credit regulations, PCI-DSS | N | No financial transactions or card payments |

Personal data is in scope, so **Skill 03 must include a security ADR** (Skill 01 §6).

## 8. Operations Policy

### 8.1 Availability

- **Service hours:** 24/7. Highest priority during school hours, 6:00–18:00 (Asia/Phnom_Penh).
- **Target:** 99.5% monthly during school hours.
- **Planned maintenance:** **Saturday 22:00 – Sunday 04:00** (Asia/Phnom_Penh) (PM confirmed 2026-12-03). Never during report-book week.
- **Peak periods:**
  - 7:00–8:00 every school day (attendance)
  - month end (score entry)
  - report-book week (parents)
  - start of the school year (enrollment)

### 8.2 Backup and Recovery

- **Backups:** daily full backup + continuous transaction-log backup (restore to any minute).
- **RTO (time to restore service):** 4 hours for the pilot; 1 hour target for national scale.
- **RPO (maximum data loss):** 5 minutes.
- **Restore test:** a restore is tested at least once per quarter.

### 8.3 Monitoring

- **Watched:** API response times (p95 / p99), error rate, database load and replication delay, Redis memory, queue length (Telegram, jobs), disk space, backup success, failed logins.
- **Alerts:** Telegram ops group + email. On-call contact `[On hold]`.
- **Pilot KPIs:** daily attendance rate per school, parents linked, report book time (see [PROJECT-PROPOSAL.md §9](PROJECT-PROPOSAL.md)).

### 8.4 Support

- **First line:** the school admin staff at each pilot school.
- **Second line:** the project team.
- **Users can report problems** with the `requestId` shown in error messages.
- **Teaching materials:** a short Khmer user guide and video for teachers and parents.

---

**Approval History**

| Date | Approver | Comment | Status |
|---|---|---|---|
| 2026-12-03 | [PM name] | Draft created from Skill 01 | DRAFT |
| 2026-12-03 | [PM name] | Approved after updates: own product (not MoEYS), shadcn/ui + Tailwind CSS frontend, no SMS. Open ⚠️ items carried into Skill 02 | APPROVED |
