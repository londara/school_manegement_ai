# ADR-006: Authentication, Sessions and External Channels

> **Status**: ACCEPTED (G2 approved 2026-12-03)
> **Date**: 2026-12-03
> **Author**: security-auditor + architect (Claude)
> **Approver**: [PM name], PM
> **Related ADR**: ADR-004, ADR-007

---

## 1. Context

- Users log in on the web (Next.js) and parents also use a Telegram bot. No SMS (CONST-TECH-05). The backend must stay stateless (NFR-SCALE-03).
- **Related requirements:** FR-AUTH-001..009, FR-PAR-001, NFR-SEC-AUTH, NFR-SEC-CHANNEL, NFR-SEC-RATE, NFR-SEC-MFA (Could)
- **Related threats:** TM-001, TM-002, TM-003, TM-014, TM-015

## 2. Decision

> **Spring Security with password login, short-lived signed JWT access tokens and rotating opaque refresh tokens in HttpOnly cookies; one origin for web and API; a Telegram webhook verified by secret header; Redis-based rate limits.**

### Main choices

| # | Topic | Decision |
|---|---|---|
| 1 | Password hashing | Argon2id (Spring Security `Argon2PasswordEncoder`), parameters tuned to ~250 ms on production CPU |
| 2 | Access token | JWT, ES256, 15 min, claims: user ID, roles, scopes, permission version; `kid` header for key rotation |
| 3 | Refresh token | 256-bit random, stored as SHA-256 hash in `user_sessions`; 30 days; rotated on each use; reuse → revoke session family |
| 4 | Cookies | `__Host-` prefixed, `HttpOnly`, `Secure`, `SameSite=Lax`; access + refresh cookies |
| 5 | Same origin | Next.js and API served on one domain (`/api/*` routed to Spring Boot by the ingress) → no CORS for the browser; CSRF double-submit token for state-changing requests |
| 6 | Lockout | 5 failures → 15 min (Redis counter per username, also for unknown names; DB fallback) |
| 7 | Permission changes | `permission_version` per user in Redis; mismatch → force token refresh |
| 8 | Telegram webhook | HTTPS endpoint with `X-Telegram-Bot-Api-Secret-Token` check; IP allow-list of Telegram ranges at the ingress; answers in ≤ 1 s and queues work (ADR-007) |
| 9 | Telegram linking | 6-digit code (hash stored), 10 min, 5 attempts, single use; one chat per user |
| 10 | Outgoing Telegram | Bot API over HTTPS; token in the secret store; per-bot rate limit ~30 msg/s via the queue |
| 11 | Rate limits | Redis token buckets per API §6.5 (Bucket4j + Redis) |
| 12 | MFA | Not in pilot (Could); design keeps a place for TOTP for directors / officers |
| 13 | Internal traffic | TLS between pods and data services; metrics / health endpoints only on the internal network |

## 3. Considered Alternatives

| # | Option | Chosen |
|---|---|---|
| A | **Own Spring Security auth with JWT + rotating refresh cookies** | **Yes** — simple, no extra server, fits stateless scaling |
| B | Keycloak (OIDC) | No for pilot — another system to run in the DC; can be added later |
| C | Server sessions in Redis | No — every request needs Redis; JWT survives Redis outage (NFR-AVAIL-04) |

## 4. Consequences

- **Positive:** login keeps working without Redis (DB fallback); no third-party identity provider.
- **Negative:** we own the security of the auth code → focused tests and Skill 05 review.

## 5. Verification

| Item | How | When | Threshold |
|---|---|---|---|
| Auth flows | Integration tests TC-001-01..07 | Every PR | Pass |
| Cookie / CSRF / headers | OWASP ZAP baseline | Every sprint | 0 HIGH |
| Webhook spoofing | Test without secret header → 401 | Every PR | Pass |

---

**Approval**

| Date | Approver | Comment | Status |
|---|---|---|---|
| 2026-12-03 | PM | G2 approved | APPROVED |
