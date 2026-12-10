# ADR-011: Transfers Across Schools — Summary Before Accepting, System-Scope Writes After a Scope Check

> **Status**: PROPOSED (the "summary only" rule is the PM's decision of 2026-12-10; the rest waits for the Sprint 7 gate)
> **Date**: 2026-12-10
> **Author**: architect + backend-developer (Claude)
> **Approver**: [PM name], PM
> **Related ADR**: ADR-004 §2.2 #1 (row-level security as the second layer), ADR-005 (audit), ADR-007 (system scope for jobs)

---

## 1. Context

- A student moves from school A to school B (FR-TRF-001..004). School B must find **the same student record** by its code, accept the student into one of its classes and then see the whole history from Grade 1 (FR-STU-006/007). A student is never copied (BR-010).
- Row-level security (RLS) in PostgreSQL limits every school to rows of its own school (ADR-004). `students.school_id` is the student's current school, so before accepting, school B **cannot see** the student, and school A cannot see school B's classes.
- Accepting must change rows of **both** schools in one transaction: a new enrollment at B, the student's current school A → B, the transfer row. Rejecting gives A's enrollment back, which is a row B may not write.
- The PM decided on 2026-12-10 that, before it accepts, the receiving school sees a **summary only**: name, code, gender, date of birth, grade, the sending school and a yearly history (year, grade, school, promoted / repeat). It sees no scores, attendance, guardians or contact data.
- **Related requirements:** FR-TRF-001..004, BR-010..014, API-TRF-01..04, NFR-SEC-ACCESS

## 2. Decision

> **A transfer row is visible to both schools. Student data crosses to the receiving school only as the summary, read with system scope after the service has checked the transfer. Accept and reject run as small system-scope writes after the user's rights were checked in the user's own transaction; they re-check the transfer under a row lock and are audited in the user's name.**

| # | Topic | Decision |
|---|---|---|
| 1 | Who sees a transfer | `student_transfers` RLS: staff of the sending **or** the receiving school (never families). School C sees nothing (V78) |
| 2 | Summary before accepting | Lists and the detail are read through `SystemReads` only after `TRANSFER_MANAGE` is checked for the caller's school, and return the summary fields and the yearly history (`v_student_history`: year, grade, school, result, status, repeater) — never averages, scores, attendance, guardians, phone or address. The student row itself stays invisible to B (RLS) |
| 3 | Writes across schools | `SystemWrites` (new, next to `SystemReads`): a `REQUIRES_NEW` transaction with system scope. Used only by accept and reject, after (a) the permission and the receiving school's scope were checked in the user's transaction, where RLS also applies, and (b) the class was checked to be the receiving school's own. Inside, the transfer is locked (`for update`) and must still be `REQUESTED` at the version the user saw; otherwise `TRANSFER_NOT_PENDING` / `VERSION_CONFLICT` |
| 4 | Accept | One transaction: new enrollment at B (refused with `ALREADY_ENROLLED` if the student is `ACTIVE` anywhere), `students.school_id` → B, transfer `ACCEPTED` with `to_enrollment_id`. Of two accepts at once, the row lock lets one win |
| 5 | Request and cancel | The sending school's own rows only, so they run in the user's scope with RLS. The request locks the student row, ends the `ACTIVE` enrollment (`TRANSFERRED_OUT`, or `COMPLETED` for a level change after grade 6 / 9) and records whether **it** ended it (`ended_enrollment`, V80). One waiting transfer per student: partial unique index (BR-013, `TRANSFER_PENDING`) |
| 6 | Cancel / reject | The enrollment the request ended becomes `ACTIVE` again, unless the student was enrolled again meanwhile (BR-002) |
| 7 | Leaving the system | `TO_OUTSIDE` has no receiving school and is final at once (`ACCEPTED`); the record stays with the sending school |
| 8 | History after accepting | The history service (S7-T05) reads earlier schools' enrollments for a student the user may now see, through `SystemReads` — the same narrow pattern |
| 9 | Audit | `INSERT` (request), `ACCEPT` / `REJECT` / `CANCEL` on `student_transfers`; the enrollment and student changes. The audit log names the user, also inside system-scope writes |

## 3. Alternatives Considered

| Option | Why not |
|---|---|
| RLS policy "a school sees a student with a transfer to it" | Opens the **whole** student row (address, encrypted class S fields, guardians through `student_guardians`) — against the PM's "summary only". RLS works per row, not per column |
| `SECURITY DEFINER` database functions for accept / reject | Not available on H2 (unit tests); business rules would live in two places (SQL and Java). The function would also have to repeat the scope rules without RLS's help |
| Copy the student into school B | Breaks "one record for life" (BR-010) and the history |

## 4. Consequences

- (+) The receiving school can act on a transfer without ever seeing data the PM did not allow.
- (+) No extra RLS rule opens student rows across schools; the second layer stays as strict as before.
- (−) Two operations write with system scope. This is limited to `TransferService`, documented here and in `SystemWrites`, re-checked under a lock and tested on PostgreSQL (`PostgresApiIntegrationTest.transferUnderRowLevelSecurity`). The security review of S7-T14 checks it.
- (−) A list or detail read through system scope must keep its `where to_school_id = ? / from_school_id = ?` filter on the checked school; the code review checks every `systemReads.read` in the module.
