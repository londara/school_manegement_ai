# Questions Log — Requirements (Skill 02)

> **Date**: 2026-12-03
> **Main document**: [REQUIREMENTS-SPEC.md](REQUIREMENTS-SPEC.md)

This log records every question raised while defining the requirements: what was asked, why, the answer, and what it changed. Questions were asked only for ambiguity / contradiction (CQ2) or decisions that need the PM's authority (CQ3).

---

## 1. Questions Answered by the PM (Skill 02)

| ID | Type | Question | Why asked | Options | Answer | Changed |
|---|---|---|---|---|---|---|
| AMB-001 | CQ2 | How many days back may a teacher enter / correct attendance? | BR-025 said "N days ⚠️" (not measurable) | Same day / 3 days / 7 days | **3 days**; older only by director | FR-ATT-003 |
| AMB-002 | CQ2 | Who locks a test period? | API open question 3: national vs per school | Per school / system-wide | **Per school** (director) | FR-SCO-004 |
| AMB-003 | CQ2 | How are rank ties shown? | DB §10 Q6 open; ranking must be testable | 1,2,2,4 / 1,2,2,3 / tie-break | **1, 2, 2, 4**, stored as a setting | FR-RES-001 |
| AMB-004 | CQ3 | Which students get logins in Phase 1? | API open question 5 | Upper secondary / 7–12 / none | **Upper secondary (10–12)** | FR-PAR-003 |
| AMB-005 | CQ2 | Priority of office dashboards in a 1–3 school pilot? | Conflict: pilot scope vs. scenario 4 and district KPI | District Should / all Must / school only | **School Must, district Should, province / national Could** | FR-RPT-001..004 |
| AMB-006 | CQ3 | Where is the system hosted? | Owner decision; affects children's data and the school agreement | Singapore cloud / Cambodia DC / decide later | **Decide in Skill 03** (with legal advice, before G2) | CONST-LEGAL-03 |
| AMB-007 | CQ3 | How long is the audit log kept? | Retention was "≥ 5 years ⚠️" | 5 y / 3 y / permanent | **5 years** | NFR-OPS-AUDIT |
| AMB-009 | CQ2 | What if a student has no official ID yet? | BR-001 now requires the official ID; new Grade 1 / outside students may not have one | Temporary ID / block enrollment / not needed | **Temporary ID** (`TMP-…`), replaced later | BR-009, FR-STU-008 |
| AMB-010 | CQ3 | Can a provincial officer (scope: one province) create / edit schools? | BR §5 and API `SCHOOL_MANAGE` had "⚠️" for provincial officers | View only / view and edit | **View only**; only the super admin manages schools | BR §5, API §4.1, FR-ADM-001 |
| AMB-011 | CQ3 | School data agreement and where data is stored | BR §7 had "⚠️" on the agreement | Decide later / remove / redo · central server / school servers | Agreement **kept, details `[On hold]`** until before the pilot; data on the **central server** | BR §7, Proposal §8, CONST-LEGAL-02/03 |
| AMB-012 | CQ3 | How long are guardian contacts kept after the student leaves? | Last `[On hold]` row of the data lifecycle table | 1 y / 3 y / permanent / Skill 03 | **1 year, then deleted** | BR §4, NFR-OPS-RET |
| AMB-008 | CQ3 | Which digits on Khmer screens? | API ERR-08 open | Western / Khmer / user setting | First Western, then **changed by PM to Khmer ០–៩** | NFR-USE-05, API ERR-08 |

## 2. Resolved by Earlier PM Decisions (no new question needed)

| ID | Item | Resolution | Source |
|---|---|---|---|
| RES-001 | Who creates schools (API open question 4) | The super admin (system operator), because the system is the owner's own product | Skill 01: owner decision |
| RES-002 | SMS for password reset (API open question 6) | No SMS; Telegram code or school admin reset | PM decision 2026-12-03 (BR-058) |
| RES-003 | Frontend design library | shadcn/ui + Tailwind CSS, latest stable | PM decision 2026-12-03 |
| RES-004 | Test database | H2 in-memory for backend unit tests | PM decision 2026-12-03 |

## 3. Open Items for Pilot Schools / Official Documents (`EXT-*`)

These are **school rules or facts the PM cannot decide alone**. They do not block G1 because the rules are stored as settings (CONST-DATA-01); they must be collected before the related sprint (see proposal §8.1).

| ID | Question | Needed by (sprint) | Affects | Status |
|---|---|---|---|---|
| EXT-001 | Max score and coefficient for each subject in each grade (real score sheet per level) | Sprint 4 (scores) | FR-ADM-006, FR-SCO-001 | OPEN for the **values** only. The structure is confirmed (BR-030: per year, grade and track, as data) |
| EXT-002 | Mention bands (ល្អប្រសើរ, ល្អ…) and percentage ranges per level | Sprint 4 | FR-ADM-007, FR-RES-001 | OPEN for the **band values** only. The rule is confirmed (BR-037: bands cover 0–100% with no gaps or overlaps) |
| EXT-003 | In which grade do science / social-science tracks start? | Sprint 2 (classes) | FR-CLS-001 | **DECIDED** (PM, 2026-12-03): grades **10–12**, stored as data per grade (can change when the official answer arrives) |
| EXT-004 | Academic calendar: start month, semester dates, which months have monthly tests | Sprint 1 (setup) | FR-ADM-005 | OPEN |
| EXT-005 | How monthly and semester averages combine into the yearly average | — | BR-035, FR-RES-001 | **RESOLVED** (PM, 2026-12-03): semester = (monthly average + semester exam) ÷ 2; year = (S1 + S2) ÷ 2; weights are settings |
| EXT-006 | Is attendance taken per day or per session (morning / afternoon)? | — | BR-020, FR-ATT-001 | **RESOLVED** (PM, 2026-12-03): **per day**, once per class per day |
| EXT-007 | Is the student identified by the official student ID? | — | BR-001, FR-STU-001 | **RESOLVED** (PM, 2026-12-03): yes, `student_code` = official student ID. The exact pattern (length / characters) is a setting, filled from a real example before Sprint 2 |
| EXT-008 | Is the official transfer letter number recorded? | — | BR-014, FR-TRF-004 | **RESOLVED** (PM, 2026-12-03): yes, on every transfer, as free text (no fixed format) |
| EXT-009 | Which certificates are issued and their numbering | Later (Could) | FR-TRF-005 | OPEN |
| EXT-010 | District office report forms and format | Sprint 7 (reports) | BR-062, FR-RPT-002 | OPEN for the **form samples** only. The rule is confirmed (BR-062: exports follow the district office forms) |
| EXT-011 | Review of Khmer UI and error messages by a native speaker (teacher) | Before G3 | NFR-USE-01 | OPEN |
| EXT-012 | Must the system follow Cambodian personal data protection rules? | — | CONST-LEGAL-01 | **RESOLVED** (PM, 2026-12-03): yes. The exact obligations are listed in the Skill 03 security ADR before G2 |
| EXT-013 | Do public schools need district office permission to use an independent system? | Before pilot agreement | CONST-LEGAL-02, RISK-011 | OPEN |

## 4. Contradictions Found

| ID | Contradiction | Resolution |
|---|---|---|
| CON-001 | Proposal scenario 4 and the KPI "district report < 1 hour" need district users, but the pilot is only 1–3 schools | AMB-005: district reports are Should; the KPI applies only if a district office joins the pilot |
| CON-002 | Old API text sent reset codes by "Telegram / SMS" while the PM decided no SMS | API-AUTH-06 updated; FR-AUTH-006 / FR-AUTH-007 |
| CON-003 | Error-message rule ERR-08 used Western digits while the PM chose Khmer digits | ERR-08 updated; NFR-USE-05 |

No other contradictions were found between the proposal, business requirements, database design and API requirements.
