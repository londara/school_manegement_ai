# ADR-002: Hosting in a Cambodian Data Center

> **Status**: ACCEPTED (G2 approved 2026-12-03) · **Amended 2026-12-03 (PM)**: object storage is **SeaweedFS** instead of MinIO (MinIO no longer publishes images); the app uses the plain S3 API, files on a developer PC go to a local folder
> **Date**: 2026-12-03
> **Author**: architect (Claude) with the PM
> **Approver**: [PM name], PM
> **Related ADR**: ADR-001, ADR-003, ADR-004

---

## 1. Context

- **Background:** all schools' data lives on one central server (AMB-011). The PM chose a **data center in Cambodia** (AMB-006), so children's personal data stays in the country. Cloud-managed services (RDS, ElastiCache) are therefore not used; the team runs the data services itself.
- **Related requirements:** CONST-LEGAL-01, CONST-LEGAL-03, NFR-AVAIL-01..04, NFR-OPS-BACKUP, NFR-SCALE-01..03
- **Related risks:** RISK-012 (data center capacity), RISK-013 (self-run operations), RISK-019 (power / network outage)

## 2. Decision

> **Run everything in a Tier III (or best available) data center in Phnom Penh, on Kubernetes, with PostgreSQL, Redis and object storage self-hosted in high-availability mode; keep backups in a second Cambodian location. Only public static files may be served through a CDN.**

### Main choices

| Component | Pilot (1–3 schools) | National scale |
|---|---|---|
| Compute | 3 VMs / servers, k3s or RKE2 Kubernetes | Larger Kubernetes cluster, autoscaling within data center capacity |
| PostgreSQL | Primary + 1 replica (CloudNativePG operator or Patroni), PgBouncer | Primary + 2–3 read replicas, more storage, partitioning (ADR-003) |
| Redis | Redis with Sentinel (3 nodes) | Redis Cluster |
| Object storage | MinIO (distributed mode) | MinIO, more nodes |
| Ingress / TLS | NGINX Ingress + cert-manager (Let's Encrypt) | Same + hardware / provider load balancer |
| CDN | Optional: only static JS / CSS / fonts / images (no personal data); personal API responses are `private, no-store` and never cached at the CDN | Recommended for national scale |
| Backups | pgBackRest full daily + continuous WAL to a **second Cambodian site**, encrypted | Same; restore drill every quarter |
| Admin access | VPN + SSH keys + bastion; no public admin ports | Same + MFA |
| Monitoring | Prometheus, Grafana, Loki, Alertmanager → Telegram ops group + email | Same |

## 3. Considered Alternatives

| # | Option | Pros | Cons | Chosen |
|---|---|---|---|---|
| A | **Data center in Cambodia** | Data stays in Cambodia (simpler for schools and data rules); low latency | Team runs DB / Redis / backups; scaling limited by DC capacity | **Yes (PM)** |
| B | AWS / GCP Singapore | Managed services, easy autoscaling | Data outside Cambodia; cloud cost at scale | No |
| C | Cambodia now, cloud later | Cheap pilot | Migration later | No (A keeps portability anyway) |

## 4. Consequences

### 4.1 Positive
- Children's data stays in Cambodia; easier to explain to schools and offices.
- Infrastructure is open-source and portable (Kubernetes, PostgreSQL, Redis, MinIO) — can move to another DC or cloud later (CONST-LEGAL-03).

### 4.2 Negative / costs
- The team operates HA databases, backups, upgrades and security patches itself (RISK-013).
- National-scale peak capacity (1M users online) must be bought or reserved in the DC ahead of time (RISK-012).
- A second backup site in Cambodia is needed.

### 4.3 Follow-up
- [ ] Choose the data center and the backup site; sign the contract (PM, before Sprint 7).
- [ ] Infrastructure as code (Terraform / Ansible + Helm) in `src/infra` (added in Sprint 1 plan).
- [ ] First restore drill before G3.

## 5. Verification / Monitoring

| Item | How measured | When | Threshold |
|---|---|---|---|
| Availability | Uptime monitoring | Monthly | ≥ 99.5% in school hours |
| Restore | Restore drill | Quarterly | RTO ≤ 4 h, RPO ≤ 5 min |
| Capacity | Load test on DC hardware | G3 | NFR-SCALE-01/02 |

---

**Approval**

| Date | Approver | Comment | Status |
|---|---|---|---|
| 2026-12-03 | PM | Hosting decided: Cambodia data center; G2 approved | APPROVED |

## Amendment A1 — SeaweedFS instead of MinIO (2026-12-03, PM decision, Sprint 2)

**Why:** MinIO no longer publishes container images or binaries for the community edition, so it cannot be kept patched in the data center.

**Decision:**

1. Object storage on the servers is **SeaweedFS** (Apache-2.0) through its **S3 API**, on encrypted volumes (ADR-004 #4); bucket `sms-files`.
2. The application uses only plain S3 calls (`S3FileStore`, AWS SDK v2 with the small JDK HTTP client), so the product can change again without code changes.
3. On a developer PC and in tests files go to a local folder (`LocalFileStore`, `~/.sms/files`) — nothing to install.
4. Files are never served from the store directly: the API streams them after checking a 15-minute signed link (HMAC, bound to the user) and the owner (`files` row-level security). The store is never exposed outside the cluster.
5. Settings: `APP_FILES_STORE=S3`, `APP_FILES_S3_ENDPOINT`, `APP_FILES_S3_BUCKET`; secrets `APP_FILES_S3_ACCESS_KEY`, `APP_FILES_S3_SECRET_KEY`, `APP_FILES_SIGNING_KEY` (Helm chart, existing Secret).

**Open:** virus scanning of uploads (ClamAV in the data center) — uploads are already limited to real `.xlsx` files without macros, zip bombs or path tricks (`XlsxUploadCheck`).
