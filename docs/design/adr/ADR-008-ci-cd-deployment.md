# ADR-008: CI / CD Pipeline, Container Images and Deployment

> **Status**: ACCEPTED (PM approved 2026-12-03)
> **Date**: 2026-12-03
> **Author**: architect (Claude)
> **Approver**: PM
> **Related ADR**: ADR-001 (stack), ADR-002 (hosting), ADR-004 (secrets), ADR-005 (audit), ADR-006 (auth)

---

## 1. Context

- Sprint 1 tasks S1-T04 (CI), S1-T17 (Helm, dev deploy), S1-T18 (synthetic data) and S1-T19 (E2E) need decisions that the G2 documents left open.
- Constraints: the developer PC has **no Docker** (PM, 2026-12-03); hosting is a Cambodian data center on k3s / RKE2 (ADR-002); no dev cluster exists yet; secrets never in Git or images (ADR-004).
- **Related requirements:** CONST-TECH-04, NFR-SEC-*, NFR-AVAIL-*, NFR-OPS-*, TEST-PLAN §1 / §5 / §7 / §8
- **Related threats:** TM-018 (supply chain), threat model §3 (management port)

## 2. Decision

> **GitHub Actions builds, tests and scans every change; images are built only in CI, pushed to GHCR with SBOM and provenance, and deployed to Kubernetes with one Helm chart. The browser reaches the API on the same origin through the ingress.**

### Main choices

1. **CI jobs** (`.github/workflows/ci.yml`): `backend` (Maven verify, H2 + PostgreSQL 18 service for RLS / migration tests, JaCoCo gate 80 / 70; fails if the PostgreSQL tests are skipped), `frontend` (lint, typecheck, Vitest gate, build), `testdata`, `helm` (lint + render, refuses an empty image tag), `e2e` (real stack + Playwright on desktop Chrome and Android emulation + synthetic data load). Branch protection requires them.
2. **Security workflows**: gitleaks over the full history (pinned binary, checksum verified; the gitleaks Action needs a paid licence for organisations), Trivy (dependencies, secrets, Helm / Dockerfile misconfiguration; HIGH / CRITICAL fail), CycloneDX SBOM, dependency review (high vulnerabilities and copyleft licences fail), CodeQL `security-extended` for Java and TypeScript, Dependabot weekly.
3. **Supply chain**: every Action pinned to a commit SHA with the version in a comment; images tagged with the commit SHA (never `latest`, the chart refuses to render without a tag); images scanned before push; build provenance (`mode=max`) and SBOM attached.
4. **Images**: one backend image for both processes (profile `api` or `worker`), layered Spring Boot jar on `eclipse-temurin:25-jre`, user 10001; web image runs the Next.js standalone `server.js` as user `node`. Both run with a read-only root file system, all capabilities dropped, seccomp `RuntimeDefault`, no service-account token.
5. **Routing**: the ingress sends `/api` to the api Service and everything else to web. The Next.js rewrite to the backend is for developer PCs only, so the web image needs no backend address. The management port 8081 (health, Prometheus) is never routed; NetworkPolicies allow it only from the monitoring namespace.
6. **Secrets**: the chart reads one existing Kubernetes Secret (`school-sms-secrets`) created outside Helm — from Vault or a KMS-encrypted Secret (ADR-004). CI uses throw-away random passwords per run.
7. **Deploy**: after CI passes on `main`, `deploy.yml` builds, scans and pushes images, then runs `helm upgrade --install --rollback-on-failure --wait` (Helm 4.3.2) in namespace `sms-dev` when the `dev` environment secret `DEV_KUBECONFIG` exists; until the cluster exists, the step is skipped with a notice.
8. **Migrations** (updated Sprint 2, RA-1-04 done): a Helm pre-install / pre-upgrade **Job** runs the same image in the `migrate` profile (Flyway, then exit 0); a failed migration stops the release before new pods start. Only this Job gets `DB_OWNER_PASSWORD`; api and worker pods run with `SPRING_FLYWAY_ENABLED=false` and hold only the `sms_app` password. CI also checks migration numbering (`.github/scripts/check-migrations.sh`, RA-1-01).
9. **Synthetic data**: Node generator in `src/infra/testdata`; refuses to load without `sms.synthetic_ok=yes` and on any database named `*prod*`; data is marked `SYN-` / `syn.`; one shared Argon2id hash.

## 3. Considered Alternatives

| Option | Why not |
|---|---|
| Testcontainers / Docker on the PC | No Docker on the PC (PM decision); CI service containers give the same coverage |
| GitLab CI / Jenkins in the data center | GitHub Actions chosen at G2; no CI server to run in Sprint 1 |
| Frontend proxies `/api` in production | Extra hop and the backend address would be baked into the image at build time |
| Separate api and worker images | Same code; one image halves build, scan and storage |
| Kustomize instead of Helm | Helm chosen in ADR-002; values files per environment are simpler for the team |

## 4. Consequences

- **Positive:** every merge is built, tested (unit, PostgreSQL, E2E), scanned and traceable to an image digest; the same chart serves dev, staging and production.
- **Negative / risks:** nothing has run on GitHub yet — the repository is not pushed (RISK: first run may need fixes); dev deploy waits for the data-center cluster; api pods hold migration credentials until the Sprint 2 follow-up.

## 5. Verification

| Check | How | When |
|---|---|---|
| Pipeline works | First push: all CI jobs green; a deliberately failing test blocks the PR | First push to GitHub |
| Images | Trivy image scan 0 HIGH / CRITICAL; provenance + SBOM attached | Every main build |
| Chart | `helm lint --strict` + render in CI; Trivy misconfiguration scan | Every PR |
| Deploy | Merge to main → pods ready in `sms-dev` | When `DEV_KUBECONFIG` is set |
