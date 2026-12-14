# Glossary

> **Status**: **DRAFT, pending G3** · **Audience**: everyone who reads the deliverables · **Date**: 2026-12-14

## School terms

| Term | Meaning |
|---|---|
| Report book (សៀវភៅតាមដាន) | The monthly and semester record a family receives: scores, average, rank and teacher comments. Web page and PDF |
| Period / test | A monthly test or a semester exam. It is locked before results are calculated |
| Result calculation | Averages, ranks (for example 3 / 45) and mentions for a class, worked out from locked scores |
| Mention | The grade band for an average (for example "Good") |
| Publish | Making calculated results visible to families. Telegram tells the parents |
| Promotion | Moving students to the next grade at year end, by their results |
| Transfer | Moving a student to another school. The receiving school accepts with a code, and the history follows the student |
| Homeroom teacher | The teacher responsible for one class |
| MoEYS | Ministry of Education, Youth and Sport (Cambodia). Its official forms are not needed for now (P-6, PM decision 2026-12-14). This is the team's own product, not a ministry system |
| Pilot | The first 1–3 schools that use the system |

## Product and requirements terms

| Term | Meaning |
|---|---|
| BR / FR / NFR / CONST | Business requirement / functional requirement / non-functional requirement / constraint. Each has an ID such as `FR-ATT-001` |
| UC | Use case |
| `// req:` tag | A comment naming the requirement a piece of code or test implements. The trace is built from these tags |
| ADR | Architecture Decision Record: one decision, its options and its reasons (`docs/design/adr/`) |
| Must / Should / Could / Won't | Requirement priority (MoSCoW) |

## Technical terms

| Term | Meaning |
|---|---|
| api / worker / web / migrate | The four kinds of pods: API requests; background jobs and PDFs; the Next.js web app; database migrations per release |
| Job | Background work (import, calculation, PDF, Telegram message) stored in the `jobs` table and run by the worker |
| Idempotency | Sending the same request twice has the same effect as sending it once. Protects users on weak networks |
| ETag / 304 | The browser already has the latest copy, so the server answers "not modified" without sending it again |
| RLS | Row-Level Security: PostgreSQL itself hides other schools' rows |
| PgBouncer | Connection pooler in front of PostgreSQL |
| Redis | In-memory store for caches, locks and rate limits |
| SeaweedFS (S3) | File storage for uploads and PDFs, used through the S3 API |
| ClamAV | Virus scanner for uploads |
| Kubernetes, Helm, HPA, PDB | The cluster; the chart that deploys the system; autoscaling by load; minimum running pods during maintenance |
| NetworkPolicy | Firewall rules between pods |
| Flyway | Database migration tool. Migrations only move forward |
| JWT, ES256 | The signed access token after login, and its signature algorithm |
| Session family | One device's login and all the refresh tokens that replace each other. Logging out ends the whole family |
| Grace window | 30 seconds in which a just-replaced refresh token still works, for weak networks. It can't revive a logged-out session (N-01) |
| Argon2id | The password hashing method |
| CSRF | Cross-site request forgery; blocked with a token header |
| Audit chain | Each audit-log row holds a hash of the previous one, so a changed row breaks the chain. Checked every night |
| RPO / RTO | Most data that may be lost (5 min) / longest time to recover (4 h) |
| p95 | 95 % of requests are faster than this |
| k6 | Load-test tool |
| Playwright, E2E | Browser tests that click through whole user flows (desktop and Android sizes) |
| axe-core, WCAG 2.1 AA | Accessibility checker and the standard it checks |
| H2 | In-memory database for fast unit tests; PostgreSQL tests run separately |

## Quality and security terms

| Term | Meaning |
|---|---|
| G1 / G2 / G3 | Approval gates: analysis, design, release |
| 7-dimension score | Weighted score (completeness, traceability, security, performance, readability, standards, tests). 90 is needed at each gate |
| L1 / L2 / L3 | Security hooks: pre-commit secret scan; CI scans; production checklist |
| CVSS | Common Vulnerability Scoring System (v3.1). 7.0 or higher blocks a release |
| Cross-validation | A second AI vendor (Codex) reviews the code independently |
| SBOM | Software Bill of Materials: the list of every component in the build |
| SAST, CodeQL | Static analysis of the source code for security bugs |
| Trivy | Scanner for known vulnerabilities in dependencies and images |
| gitleaks | Scanner for secrets committed to git |
| PII | Personally identifiable information: names, phones and so on. Sensitive fields are encrypted in the database |
