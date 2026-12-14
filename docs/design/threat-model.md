# Threat Model — School Management System

> **Skill**: `03-draft-dev-plan` (design, before G2)
> **Lead**: architect / **Review**: security-auditor (Claude)
> **Method**: STRIDE + attack surface
> **Date**: 2026-12-03
> **Update when**: architecture, external channels or personal-data handling change (record the change in an ADR)

---

## 1. Scope / Trust Boundaries

- **System:** Next.js web, Spring Boot api + worker, PostgreSQL, Redis, MinIO, Telegram integration, backups, admin access — see [architecture-overview.md](architecture-overview.md).
- **Trust boundaries:**
  - **B1** Internet ↔ ingress (users, Telegram)
  - **B2** ingress ↔ web / api pods
  - **B3** api / worker ↔ data services (PostgreSQL, Redis, MinIO)
  - **B4** worker ↔ Telegram Bot API (outbound)
  - **B5** operators ↔ cluster (VPN / bastion)
  - **B6** production ↔ backup site
  - **B7** api ↔ AI provider (Phase 2)
- **Assets:** children's personal data (class P), sensitive data (class S: ethnicity, disability, ID Poor), scores and results (integrity), credentials / tokens / codes, Telegram bot token, signing and encryption keys, audit logs, backups.

### Data flow

```mermaid
flowchart LR
  U[Users] -->|B1 HTTPS| ING[Ingress]
  TG[Telegram] -->|B1 webhook| ING
  ING -->|B2| WEB[Next.js] & API[api]
  WEB --> API
  API -->|B3| PG[(PostgreSQL)] & RD[(Redis)] & MN[(MinIO)]
  WK[worker] -->|B3| PG & RD & MN
  WK -->|B4| TGA[Telegram Bot API]
  OPS[Operators] -->|B5 VPN| K8S[Cluster]
  PG -->|B6| BK[(Backup site)]
  API -.->|B7 Phase 2| AI[AI provider]
```

## 2. STRIDE Analysis

| ID | Component / flow | STRIDE | Threat | Impact | Mitigation | Linked ADR / REQ |
|---|---|---|---|---|---|---|
| TM-001 | Login (B1) | **S** | Password guessing / credential stuffing | High | Lockout 5 / 15 min, rate limits, Argon2id, generic errors | ADR-006, NFR-SEC-AUTH, NFR-SEC-RATE |
| TM-002 | Session cookies (B1) | **S** | Stolen refresh token reused | High | Rotation + reuse detection (a token replaced less than 30 s ago may be used once more, for answers lost on weak networks and two tabs: release review MJ-01, 2026-12-14), HttpOnly / Secure / `__Host-`, logout everywhere | ADR-006, FR-AUTH-004/005 |
| TM-003 | Telegram webhook (B1) | **S** | Fake Telegram updates link a chat to another parent | High | Secret header, Telegram IP allow-list, one-time 6-digit code (hash, 10 min, 5 tries) | ADR-006, FR-PAR-001 |
| TM-004 | Scores / results (B2–B3) | **T** | Teacher or attacker changes locked or other classes' scores | High | Assignment check, period lock, optimistic locking, audit hash chain | ADR-005, FR-SCO-002/004 |
| TM-005 | Requests (B2) | **T** | CSRF on state-changing requests | Medium | SameSite cookies + CSRF token, same origin | ADR-006 |
| TM-006 | Student API (B2) | **I** | IDOR: reading another school's / child's record | High | Scope check + RLS + 404 outside scope | ADR-004, NFR-SEC-ACCESS |
| TM-007 | Sensitive fields (B3) | **I** | DB dump exposes disability / ethnicity / ID Poor | High | Column encryption (AES-256-GCM), keys in Vault | ADR-004, NFR-SEC-PII |
| TM-008 | Logs (B2–B5) | **I** | Personal data or tokens in logs | Medium | Allow-list logging, log-scan test, Loki access control | ADR-004, NFR-SEC-LOG |
| TM-009 | Cache / CDN (B1–B3) | **I** | Personal report book cached at CDN or shared cache | High | `private, no-store` on personal responses; CDN only static; no class S in Redis; cache keys include scope | ADR-003, ADR-004 |
| TM-010 | Exports / PDFs (B3) | **I** | Leaked download link | Medium | Signed URLs (15 min), files expire 30 days, permission re-check | ADR-004, FR-OPS-002 |
| TM-011 | Backups (B6) | **I** | Backup copy stolen | High | Encrypted backups, separate key, restricted site access | ADR-002, ADR-004 |
| TM-012 | Test data | **I** | Real student data in dev / staging | High | Synthetic data only; policy check in Skill 05 | ADR-004, TEST-PLAN §8 |
| TM-013 | Audit (B3) | **R** | Director denies unlocking a period / changing scores | Medium | Append-only audit with reason, hash chain, request ID | ADR-005, FR-OPS-001 |
| TM-014 | API (B1) | **D** | Flood of requests in report-book week / attack | High | Rate limits, CDN for static files, autoscaling, caching, circuit breakers | ADR-003, ADR-006, NFR-SCALE-01 |
| TM-015 | Imports (B1–B3) | **D / T** | Huge or malicious Excel (zip bomb, formulas) | Medium | 10 MB limit, `.xlsx` only, streaming parser, virus scan, formulas ignored | NFR-SEC-INPUT, API-JOB-03 |
| TM-016 | Jobs (B3) | **D** | Duplicate / runaway ranking jobs | Medium | Per-school lock, idempotency, job limits | ADR-007 |
| TM-017 | Telegram (B4) | **D** | Telegram limits / outage block alerts | Medium | Priority queue, back-off, rate limiter; core features independent | ADR-007, NFR-AVAIL-04 |
| TM-018 | Roles (B2) | **E** | Director grants SUPER_ADMIN / wrong scope | High | Role hierarchy check, scope CHECK constraint, audit | ADR-004, FR-ADM-002 |
| TM-019 | Admin access (B5) | **E** | Stolen operator credentials | High | VPN + SSH keys + bastion, MFA for operators, least privilege, no public admin ports | ADR-002 |
| TM-020 | Injection (B2–B3) | **T / E** | SQL injection, XSS in names / announcements | High | Parameterized SQL, Bean Validation, React escaping + CSP, SAST | NFR-SEC-INPUT, TEST-PLAN §5 |
| TM-021 | Dependencies (supply chain) | **T / E** | Vulnerable or malicious library | High | Dependabot, Trivy, CodeQL, SBOM, pinned versions, lockfiles | TEST-PLAN §5, ADR-001 |
| TM-022 | AI (B7, Phase 2) | **I** | Child data sent to AI / prompt injection via comments | Medium | Minimum data, no names, logging, output only as suggestion | BR-072, FR-AI-* (Won't in pilot) |

> All seven trust boundaries were checked against all six STRIDE categories. Categories not listed for a boundary were judged not applicable: B4 has no inbound requests, so spoofing and elevation of privilege don't apply there. B6 is covered by TM-011 and TM-019.

## 3. Attack Surface

| Surface | Exposure | Authentication / authorization | Input validation | Notes |
|---|---|---|---|---|
| Web app (Next.js) | Internet | Cookies + CSRF | Zod forms + server validation | CSP, no inline scripts |
| REST API `/api/v1` | Internet (same origin) | JWT cookie, permission + scope + RLS | Bean Validation, unknown fields rejected | Rate limits |
| Public endpoints (login, reset) | Internet | None (rate-limited) | Strict | Generic responses |
| Telegram webhook | Internet (Telegram IPs) | Secret header + IP allow-list | Update schema check | Answers ≤ 1 s |
| File upload (imports) | Logged-in users | Permission | Type / size / virus / streaming | Formulas ignored |
| Health / metrics | Internal only | Network policy | — | Not routed by ingress |
| Operator access | VPN | SSH keys + MFA + bastion | — | Audited |
| Data services | Internal | Credentials from Vault, TLS | — | Network policies |

## 4. Open Threats / Residual Risk

| ID | Threat | Status | Residual risk | Decision | Approval |
|---|---|---|---|---|---|
| TM-019 | Operator account compromise | MITIGATED (design) | Medium — small team, shared duties | Accept for pilot; review at national scale | PM — **accepted** 2026-12-03 |
| TM-014 | National-scale DDoS beyond DC capacity | MITIGATED (design) | Medium — depends on DC / upstream protection | Accept for pilot; buy DDoS protection before national rollout (RISK-012) | PM — **accepted** 2026-12-03 |
| TM-022 | AI data exposure | N/A in pilot | — | Re-assess before Phase 2 | PM |

> No threat equivalent to CVSS ≥ 7.0 is left without a mitigation, so nothing blocks G2.

## 5. Completion Checklist

- [x] STRIDE checked for every trust-boundary flow (not-applicable cases explained)
- [x] Every threat has a mitigation and an ADR / requirement link (0 orphans)
- [x] Attack surface table with authentication and validation
- [x] Residual risks accepted by the PM (G2, 2026-12-03)
- [x] High-impact threats linked to G2 / G3 blocking rules (Skill 05 verifies)
