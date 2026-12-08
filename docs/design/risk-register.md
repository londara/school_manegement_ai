# Risk Register — School Management System

> **Date**: 2026-12-03
> **Source**: [PROJECT-PROPOSAL.md §10](../planning/PROJECT-PROPOSAL.md) (RISK-001..011) + new risks from Skill 03 (RISK-012..020)
> **Review**: at the end of every sprint by the PM

**Scales:** Impact / Probability = H / M / L · Strategy = Avoid / Reduce / Transfer / Accept

| ID | Title | Area | Impact | Prob. | Strategy | Response plan | Owner | Monitor at |
|---|---|---|---|---|---|---|---|---|
| RISK-001 | School rule values (max scores, mention bands, tracks, calendar) not collected in time | External | H | M | Reduce | Rules are settings (CONST-DATA-01); collect EXT-001..004 from pilot schools before Sprint 2 / 4; build with sample values | PM | Each sprint review |
| RISK-002 | Weak internet at schools during attendance | External | M | M | Reduce | Small requests, idempotent retries, 3-day correction window, phone-first UI | Frontend lead | Pilot week 1 |
| RISK-003 | Teachers find the system hard to use | External | H | M | Reduce | Phone-first teacher menu, usability test with 3 teachers in Sprint 3, Khmer guide and video | PM | Sprint 3, pilot |
| RISK-004 | Existing school data messy or incomplete | External | M | H | Reduce | Excel templates with row-level errors, all-or-nothing import, temporary IDs (FR-STU-008) | Backend lead | Sprint 2, launch |
| RISK-005 | Leak of children's personal data | Security | H | L | Reduce | ADR-004 controls, threat model, Skill 05 audit, breach runbook | security-auditor / PM | Every PR, G3 |
| RISK-006 | Data rules / legal obligations unclear | External | H | M | Reduce | Legal advice before pilot (RISK-020); data kept in Cambodia (ADR-002) | PM | Before pilot |
| RISK-007 | Telegram limits or outage delay messages | External | M | M | Reduce | Priority queue, rate limiter, web access always works (ADR-007) | Backend lead | Sprint 6, report weeks |
| RISK-008 | Scope grows during the pilot | Schedule | M | H | Avoid | Fixed Phase 1 scope (MoSCoW); new requests to backlog; PM approves changes | PM | Each sprint review |
| RISK-009 | Small team; key-person dependency | People | M | M | Reduce | Code reviews, ADRs, agent-written docs, pairing on critical modules | PM | Monthly |
| RISK-010 | One approver for all gates (no independent review) | Process | M | M | Reduce | Skill 05 quality + security review + cross-model check; demo to pilot directors before G3 | PM | G2, G3 |
| RISK-011 | Public schools need district / MoEYS permission for a private system | External | H | M | Reduce | Talk to pilot directors and district office early; data agreement before pilot | PM | Before pilot agreement |
| RISK-012 | Cambodian data center cannot provide national-scale peak capacity / DDoS protection | Technical | H | M | Reduce | Size and reserve capacity before province rollout; load test on DC hardware at G3; upstream DDoS protection; design stays portable | Architect | G3, before province rollout |
| RISK-013 | Self-run PostgreSQL / Redis / backups too much work for a small team | Technical | H | M | Reduce | Operators (CloudNativePG, Redis Sentinel), infrastructure as code, runbooks, monitoring + alerts, quarterly restore drill; consider a managed DC service contract | Architect | Monthly |
| RISK-014 | H2 unit tests behave differently from PostgreSQL (partitions, RLS, jsonb, `NULLS NOT DISTINCT`) | Technical | M | H | Reduce | PostgreSQL integration tests on the local `sms_test` database for those features; migration reviews keep db/h2 in step (ADR-003) | QA lead | Every PR |
| RISK-015 | Spring Boot 4 / Java 25 libraries not yet compatible | Technical | M | M | Reduce | Check compatibility before adding a library; prefer Spring-managed dependencies; fallback list | Backend lead | Sprint 1 |
| RISK-016 | Telegram rate limits at national scale (~3M parents) | Technical | M | H | Reduce | Spread notices by school / province, priorities, multiple bots if allowed, short notice + web link | Backend lead | Before province rollout |
| RISK-017 | Khmer name search quality (pg_trgm on Khmer script) | Technical | M | M | Reduce | Test with real Khmer names in Sprint 2; fallback: normalized search column / Latin name search | Backend lead | Sprint 2 |
| RISK-018 | Frequent breaking changes in Next.js / shadcn / Tailwind | Technical | L | M | Accept | Pin versions per release; upgrade once per phase with tests | Frontend lead | Each release |
| RISK-019 | Power or network outage at the data center | Technical | H | L | Reduce | Tier III DC, backup site, RTO 4 h runbook, status notice to schools | Architect | Monthly |
| RISK-020 | Cambodian personal data protection obligations differ from ADR-004 assumptions | External | M | M | Reduce | Legal check before pilot; update ADR-004 and data agreement | PM | Before pilot |
| RISK-021 | Local Redis is the Windows build 3.0.504 (no Streams, no ACL) while servers run Redis 8 — features that need Redis 5+ behave differently locally | Technical | M | M | Reduce | Use only commands available in both until Sprint 2; decide the job-queue transport before Sprint 2 (Redis 5+ locally via WSL, or PostgreSQL-based queue with SKIP LOCKED instead of Streams — ADR-007 update) | Architect | **Closed 2026-12-03**: PM chose the PostgreSQL queue (SKIP LOCKED), so no Streams are needed (ADR-007 amended) |
| RISK-022 | Uploaded Excel files are not virus-scanned yet (no ClamAV in the data center) | Security | M | L | Reduce | Uploads are limited to real `.xlsx` files without macros, zip bombs or path tricks (`XlsxUploadCheck`), 10 MB, owner-only; **S3-T12 (2026-12-08): scan hook built** — every upload is sent to ClamAV (clamd `INSTREAM`) before it is stored; infected → `FILE_REJECTED`, scanner not answering → refused as busy (never stored unscanned); Helm default `CLAMD` at `clamav:3310`, dev and PC `NONE`. **Open:** deploy ClamAV in the data center | Security auditor | Before pilot (S7) |

**Top 3** (impact × probability): RISK-001 (school rules), RISK-012 (DC capacity), RISK-013 (self-run operations).
