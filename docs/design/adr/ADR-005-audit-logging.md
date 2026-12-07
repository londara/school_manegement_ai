# ADR-005: Audit Logging

> **Status**: ACCEPTED (G2 approved 2026-12-03)
> **Date**: 2026-12-03
> **Author**: architect + security-auditor (Claude)
> **Approver**: [PM name], PM
> **Related ADR**: ADR-003, ADR-004

---

## 1. Context

- Scores, results, enrollments, transfers and roles must be traceable ("who changed this score?") for **5 years** (AMB-007). Attendance **corrections** are audited; first entries are not (BR-025).
- **Related requirements:** FR-OPS-001, NFR-OPS-AUDIT, BR-025, BR-056
- **Related threats:** TM-004, TM-013

## 2. Decision

> **Write audit records in the same transaction as the business change, from the service layer, into an append-only, partitioned `audit_logs` table with a hash chain per day; archive after 2 years online and delete after 5 years.**

### Main choices

1. **Where:** an `AuditService` called by domain services (not database triggers), so the record has the user, request ID, reason (e.g. unlock reason) and only the changed fields.
2. **Same transaction:** the business change and its audit row commit together (no lost audit records).
3. **Content:** `user_id`, `action`, `table_name`, `record_id`, `school_id`, `request_id`, `reason`, `old_data` / `new_data` (jsonb, changed fields only; class S fields stored as `"[encrypted]"`).
4. **Append-only:** the application DB user has `INSERT` + `SELECT` only on `audit_logs`; `UPDATE` / `DELETE` revoked. Retention jobs run under a separate role.
5. **Tamper evidence:** each row stores `hash = sha256(prev_hash + row)` within a daily chain; a nightly job verifies the chain and alerts on a break.
6. **Partitioning and retention:** monthly partitions; after 2 years moved to archive storage (compressed, encrypted, in Cambodia); dropped after 5 years.
7. **What is audited:** create / update / delete of students, guardians links, enrollments, scores, period lock / unlock, results calculate / publish, transfers, users / roles / permissions, attendance corrections, logins (separate `login_history`).

## 3. Considered Alternatives

| # | Option | Chosen |
|---|---|---|
| A | **Service-layer audit in the same transaction** | **Yes** |
| B | Database triggers | No — no user / reason context; heavy on 300M-row writes |
| C | Change data capture (Debezium) to a log store | No — extra systems for the pilot |

## 4. Consequences

- **Positive:** complete, trustworthy history for disputes about grades.
- **Negative:** extra write per change (small; first attendance entries excluded).

## 5. Verification

| Item | How | When | Threshold |
|---|---|---|---|
| Coverage | Integration test per audited action | Every PR | 100% audited actions |
| Append-only | Test that UPDATE / DELETE fail for the app role | Every PR | Fails as expected |
| Chain | Nightly verification | Daily | 0 breaks |

---

**Approval**

| Date | Approver | Comment | Status |
|---|---|---|---|
| 2026-12-03 | PM | G2 approved | APPROVED |
