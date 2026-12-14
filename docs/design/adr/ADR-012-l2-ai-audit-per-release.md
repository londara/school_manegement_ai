# ADR-012: L2 AI Security Audit Runs per Release, Not per Push

> **Status**: ACCEPTED (PM, 2026-12-14, in /08-harness audit)
> **Date**: 2026-12-14
> **Author**: security-auditor (Claude)
> **Approver**: [PM name], PM
> **Related ADR**: ADR-004 (security), ADR-008 (CI/CD); Skill 07 finding VS-002

---

## 1. Context

The harness L2 template (`hooks/ci-security-auditor.yml`) has a CI step that calls an AI security auditor on every push, through `HARNESS_AI_AUDIT_SCRIPT`. It refuses to pass while that script is missing. This project's Security workflow (`.github/workflows/security.yml`) took over the template's scanners (gitleaks, Trivy, SBOM, dependency review) and runs CodeQL. It has **no** AI step.

An AI audit step in CI would send the repository to an outside model on every push. The PM approved sending source to OpenAI (Codex) for release reviews on 2026-12-14, not for every push.

## 2. Decision

> **The L2 AI audit is a per-release review run by people with agents, recorded in the repository. It is not a CI step.**

For every release candidate (every G3 round):

| Step | Who | Record |
|---|---|---|
| Security audit (OWASP, PII, secrets, audit log, key management) | security-auditor agent | `security/audit-release-N.md` |
| Independent code review and 7-dimension score | code-reviewer agent, briefed with the code, not the author's conclusions | `reviews/code-review-release-N.md` |
| Cross-validation by another vendor, scored with CVSS v3.1 | Codex, fed a stdin bundle with secrets checked out; no file system access | `reviews/cross-validation-N.md` |
| Blocking rule | Any finding at or above CVSS 7.0 blocks G3 | `reviews/verdict-release-N.md` |

The automated per-push L2 stays as it is: gitleaks, Trivy, SBOM, dependency review with the licence deny list, and CodeQL, on `dev` and `main`.

## 3. Alternatives Considered

| # | Option | Why not chosen |
|---|---|---|
| A | AI audit script in CI on every push | Sends the source outside on every push, beyond what the PM approved. Needs an API key in CI. Its findings would still need a person to judge them |
| B | No AI audit | Leaves the harness L2 requirement unmet |
| C | **Per-release audit with agents and a second vendor** | Chosen. It has already found the CVSS 8.8 blocker (CR-01) and the N-01, N-02 and CX-R2-01 defects |

## 4. Consequences

- Between releases, AI review depends on the team running it. The automated scanners still run on every push.
- Every round leaves dated reports, so an auditor can see each AI review and what was done about it.
- Skill 07 should treat VS-002 as met by this ADR once it is approved.
