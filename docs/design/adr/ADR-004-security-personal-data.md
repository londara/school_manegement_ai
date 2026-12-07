# ADR-004: Security of Children's Personal Data (Security ADR)

> **Status**: ACCEPTED (G2 approved 2026-12-03)
> **Date**: 2026-12-03
> **Author**: security-auditor + architect (Claude)
> **Approver**: [PM name], PM
> **Related ADR**: ADR-002, ADR-003, ADR-005, ADR-006
> **Why required**: Skill 01 §6 — personal data is in scope, so a separate security ADR is mandatory.

---

## 1. Context

- **Background:** the system stores children's personal data (names, dates of birth, addresses, guardians' phones) and sensitive data (ethnicity, disability, ID Poor status). It must follow Cambodian personal data protection rules (CONST-LEGAL-01) and a data agreement with each school (CONST-LEGAL-02).
- **Related requirements:** NFR-SEC-PII, NFR-SEC-ACCESS, NFR-SEC-LOG, FR-STU-004, BR-053, NFR-OPS-RET, CONST-LEGAL-01/02/03
- **Related threats:** TM-006 … TM-012 in [threat-model.md](../threat-model.md)

## 2. Decision

> **Collect only what is needed, keep it in Cambodia, protect it in three access layers, encrypt it in transit and at rest (with extra column encryption for the most sensitive fields), never put it in logs or shared caches, and delete it on the confirmed schedule.**

### 2.1 Data classes

| Class | Examples | Rules |
|---|---|---|
| **S — Sensitive** | ethnicity, disability + note, ID Poor level + number | Separate permission `STUDENT_SENSITIVE_VIEW`; **column-encrypted** (AES-256-GCM, application-level); never cached, logged or exported without the permission; officers see counts only |
| **P — Personal** | names, date of birth, address, phone, Telegram chat ID, photo (later) | Role + scope access; phone masked in lists; never in logs; encrypted at rest (disk / backup) |
| **E — Educational** | enrollments, attendance, scores, results | Role + scope access; parents only own children, published results only |
| **O — Operational** | audit logs, login history | Restricted to audit roles; retention per BR §4 |

### 2.2 Controls

| # | Control | Requirement |
|---|---|---|
| 1 | Three-layer access: permission → scope → PostgreSQL row-level security (`SET LOCAL app.school_ids` per transaction) | NFR-SEC-ACCESS |
| 2 | 404 for records outside scope (no ID probing) | NFR-SEC-ACCESS |
| 3 | TLS 1.2+ everywhere, including inside the data center between app and DB / Redis | NFR-SEC-CHANNEL |
| 4 | Disk / volume encryption on DB, Redis persistence, MinIO and backups (LUKS / encrypted volumes); backups encrypted with a separate key | NFR-SEC-PII |
| 5 | Column encryption for class S fields with keys from the key store (see §2.3); search on these fields not allowed | NFR-SEC-PII |
| 6 | Log filter: structured logging with an allow-list of fields; tests fail if a test log contains a known PII value | NFR-SEC-LOG |
| 7 | Caches: no class S data in Redis; CDN only for public static files | NFR-SCALE-05 |
| 8 | Exports (Excel / PDF) follow the same permissions; files expire after 30 days; download links valid 15 minutes | FR-OPS-002 |
| 9 | Test environments use **synthetic data only** — no real student data outside production | TEST-PLAN §8 |
| 10 | Retention jobs: guardian contacts deleted 1 year after the last linked student leaves; other rows per BR §4 | NFR-OPS-RET |
| 11 | Data subject requests (correction, access) handled by the school admin through normal screens; deletion follows the retention table | CONST-LEGAL-01 |
| 12 | Breach response: runbook — detect, contain, notify the PM and affected schools within 72 hours, record in the incident log | CONST-LEGAL-01 |

### 2.3 Key management

- Application secrets (DB passwords, JWT signing keys, Telegram bot token, column-encryption key) stored in **HashiCorp Vault** (self-hosted, ADR-002) or, for the pilot, Kubernetes Secrets encrypted at rest with a KMS plugin — never in Git or images.
- JWT signing keys rotated every 90 days (two active keys during rotation); column-encryption key rotated yearly with re-encryption job.
- gitleaks blocks secrets in commits (L1 hook).

### 2.4 Legal follow-up

- The exact obligations of the Cambodian personal data protection rules (consent, breach notice period, data-subject rights) are **checked with legal advice before the pilot**; this ADR is updated if they differ from §2.2 #11–12 (tracked as RISK-020).

## 3. Considered Alternatives

| # | Option | Chosen |
|---|---|---|
| A | **Class-based controls + column encryption for class S only** | **Yes** — protects the most harmful data without making every query slow |
| B | Encrypt all personal columns | No — breaks search / sorting on names; little extra benefit with disk encryption |
| C | Disk encryption only | No — a DB dump would expose sensitive fields |

## 4. Consequences

- **Positive:** a database leak does not expose disability / ethnicity / ID Poor data; access is enforced twice (app + DB).
- **Negative:** encrypted fields cannot be filtered in SQL — statistics on them come from nightly summary counts computed by a trusted job.
- **Follow-up:** S1 tasks for RLS setup, log filter, Vault / secrets; Sprint 2 for column encryption on student fields.

## 5. Verification

| Item | How | When | Threshold |
|---|---|---|---|
| Access control | Integration tests per role (other school → 404) + RLS tests on PostgreSQL | Every PR | 100% pass |
| PII in logs | Automated log scan in tests | Every PR | 0 findings |
| Encryption | Security audit (Skill 05) | G3 | Pass |
| Secrets | gitleaks / Trivy | Every commit / PR | 0 findings |

---

## Implementation note — class S column encryption (Sprint 2, S2-T08)

No decision changed; this records how §2.2 #5 and §2.3 were built.

| Item | How |
|---|---|
| Fields | ethnicity, disability + note, ID Poor flag + level + number, stored together as one JSON value in `students.sensitive_enc` with `sensitive_key_id` |
| Cipher | AES-256-GCM, random 96-bit IV per value, 128-bit tag (`ColumnCrypto`). Associated data `students.sensitive:<id>` binds the value to its row, so a value copied to another student does not decrypt |
| Keys | Servers: `APP_CRYPTO_KEYS` (`1:<Base64 32 bytes>[,2:...]`) and `APP_CRYPTO_ACTIVE_KEY_ID` from the secret store; the app refuses to start without them. Rotation: add key 2, make it active, re-encrypt in a job, then remove key 1. Developer PC / tests: one key generated once in `~/.sms/column-key` (outside the repository). The migration Job runs without keys (`app.crypto.required=false`) |
| Access | Read and write only with `STUDENT_SENSITIVE_VIEW` for the student's school; every read of a filled value writes an audit record `READ_SENSITIVE`; audit entries for changes say only `sensitiveChanged`, never the values; not in lists, caches or imports |

**Approval**

| Date | Approver | Comment | Status |
|---|---|---|---|
| 2026-12-03 | PM | G2 approved | APPROVED |
