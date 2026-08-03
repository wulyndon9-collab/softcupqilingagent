# Production readiness and residual-risk ledger

This document records what this repository enforces and what still requires engineering or external infrastructure. It deliberately does not claim absolute safety, immutability, or exactly-once host side effects.

## Implemented evidence boundaries

| Priority | Boundary | Enforcement and evidence |
| --- | --- | --- |
| P0 | Authentication | `prod` requires `jwt-auth` and PostgreSQL. JWT issuer, HTTPS, audience, signature, `exp`, `nbf`, typed roles and permissions are validated. Invalid identity claims fail as JSON 401; authorization failures are JSON 403. |
| P0 | Single security domain | Actor, approval, lease, execution, audit, RAG, and MCP state belongs to one installation. Resource access remains permission guarded, and guessed unavailable IDs use non-enumerable failures. |
| P0 | Approval concurrency | Conditional PostgreSQL updates allow only `PENDING` and unexpired decisions; lease uniqueness and status checks are database constraints. In-memory and PostgreSQL concurrency tests cover approve/approve, approve/reject, and lease consumption. |
| P0 | Execution replay | API submission persists `PENDING` work and returns 202; a separately configurable worker claims it atomically. Installation-wide idempotency and lease uniqueness return the original execution. Heartbeats extend ownership; expired non-idempotent locks become `RECOVERY_REQUIRED`, never automatic retry. Queued cancellation and human-only recovery APIs are permission/audit guarded. |
| P0 | Command injection | Tools use fixed argv templates, reject shell wrappers/control characters/path forms, bound time/output/concurrency, clear inherited environment, and terminate descendants on timeout. |
| P1 | Audit integrity | V2 events use HMAC-SHA256, key IDs, sequence constraints, append-only inserts, and a forced row-version update around chain-head selection. Integrity permissions are separate from ordinary audit viewing. |
| P1 | Audit key custody | `prod` rejects the local/environment key mode. The mounted-file provider reads Base64 keys from a bounded, traversal-safe read-only secret directory, retains historical key IDs for verification, checks Linux permissions, and fails startup when the current key is missing. A custom KMS/Vault bean can implement `AuditKeyProvider`. |
| P1 | Audit anchor delivery | V7 transactionally coalesces each trace's newest signed chain head into a durable outbox. A lock/expiry worker publishes privacy-reduced, stable anchor IDs with bounded exponential retry; a newer head created during publication remains pending. Metrics, health, alerts, and an idempotent bounded local substitute are tested. `prod` requires an external publisher bean. |
| P1 | Secret exposure | Error and audit text redact common Authorization, Bearer/JWT, API key, password, Cookie, PEM, DSN, and URL-query secrets; request IDs accept only bounded safe ASCII. |
| P1 | RAG boundary | Keyword and vector/Milvus retrieval use one installation-wide corpus, require business permissions, and produce bounded untrusted planner context. |
| P1 | Bounded APIs | Approval and audit repositories perform bounded `LIMIT/OFFSET` queries. Public page size is capped at 200. Planner/RAG payload dimensions and canonical action depth/nodes/strings are bounded. |
| P1 | Admission control | `ApiRateLimiter` is a replaceable SPI. The single-process implementation keys high-cost endpoints by policy+actor+client address, is itself key-bounded, and returns 429/`Retry-After`. `prod` requires a distributed adapter. |
| P2 | Browser auth | Production build defaults to OIDC Authorization Code + PKCE, keeps access tokens in memory, stores only transient verifier/state in session storage, sends no client secret, and rejects non-HTTPS public IdP endpoints. |
| P2 | Container | Backend image runs as an unprivileged user. The production example drops Linux capabilities, enables `no-new-privileges`, uses a read-only root, bounded `/tmp`, resource limits, and does not launch infrastructure databases. |
| P2 | Operational signals | Prometheus exports bounded authentication, approval, lease, execution, worker, audit-integrity, and RAG signals plus standard HTTP/JVM/Hikari metrics. JWT scraping requires `metrics.read`; worker health degrades after consecutive failures; tested alert rules and a recovery/SLO runbook are included. |

## External production configuration

Required profiles are `prod,jwt-auth,postgres`. Inject all secrets from a secret manager; do not use an env file in production. Required inputs include OIDC issuer/audience, least-privilege PostgreSQL credentials, a protected mounted audit key directory/current key ID (or custom `AuditKeyProvider` bean), LLM/provider credentials, and an externally supplied distributed `ApiRateLimiter` bean with `SAFEOPS_RATE_LIMIT_MODE=distributed`. Terminate TLS at a trusted proxy and restrict the backend bind address/network policy.

Use a PostgreSQL application role that can insert/update business state and insert audit events but cannot update/delete audit events. A separate migration role should own DDL. The production profile initializes positive `statement_timeout` and `lock_timeout` values and applies a JdbcTemplate query timeout; also enforce them at the database role. Back up PostgreSQL with PITR and test restoration; separately back up/rebuild Milvus data.

## Residual risks and next priority

| Priority | Residual risk | Required next action |
| --- | --- | --- |
| P0 | Host command side effects cannot be committed atomically with PostgreSQL. A process can die after a command succeeds but before result persistence. Running local processes also have no execution-ID-addressable kill channel. | Keep non-idempotent uncertain work manual. Implement the provided `RemoteExecutionClient` SPI with mTLS, durable remote idempotency, capability tokens, signed evidence, and active cancellation. Never market this as strict exactly-once. |
| P1 | Key bytes can be mounted by Vault/CSI and chain heads have a durable publication outbox, but no native KMS signer or immutable external publisher adapter ships. | Supply KMS-backed `AuditKeyProvider` and idempotent `AuditAnchorPublisher` implementations. Until an external system acknowledges anchors, do not claim DBA-resistant immutability. |
| P1 | RAG uses an installation-wide corpus; document deletion, expiry, provenance checksum, and per-principal ACL are incomplete. | Extend the vector schema and filter compiler, add deletion/re-embedding workflows, and prove ACL behavior against real Milvus. |
| P1 | Current bounded pagination is offset-based and existing paths are unversioned. Large offsets become expensive and future schema changes can break clients. | Add versioned `/api/v1` cursor contracts while retaining the current maximum page size. |
| P1 | The repository defines but does not ship a Redis/Bucket4j distributed limiter. | Supply and failure-test an external `ApiRateLimiter` adapter; production intentionally fails closed without one. |
| P2 | Prometheus, health state, alert rules, and candidate SLOs exist, but no OpenTelemetry exporter, rendered dashboard, or load/soak benchmark report exists. | Add trace export and establish measured capacity/SLOs before launch; do not page on provisional thresholds without tuning. |
| P2 | Frontend tests cover OIDC security helpers only; no browser E2E/SSE recovery suite exists. | Add component and Playwright suites for login, approval collision, duplicate execution, token expiry, and recovery. |
| P2 | CodeQL and dependency review are configured, but no Kubernetes/Helm package, SBOM/signing provenance, container scan, or explicit license policy exists. | Add deployment manifests and remaining supply-chain gates; remove the legacy tracked release tarball from a future reviewed commit. |

## Recovery runbook

1. For `RECOVERY_REQUIRED`, do not retry an irreversible tool automatically. Wait until any retained worker lock/quarantine has expired, inspect host state and audit/execution evidence, then have a human `RECOVER_EXECUTION` administrator call the recovery endpoint with a reason and confirmed resolution. `verified=false` remains visible.
2. If audit verification fails, stop high-risk execution, preserve database and application logs, rotate the signing key only after evidence capture, and compare with external backups or anchors.
3. If PostgreSQL is unavailable, fail readiness and stop accepting state-changing work. Restore service only after Flyway state and constraints validate.
4. If Milvus is unavailable, treat vector RAG as a provider failure; do not remove permission checks or silently change retrieval semantics to restore results.
5. After disaster recovery, run Flyway validation, full integrity sampling, approval/lease consistency queries, and a controlled safe-retry execution before reopening risky operations.

## Verification commands

Backend: `mvn -B test`, `mvn -B verify`, and `mvn -B package`. PostgreSQL concurrency tests require a reachable Docker daemon and must be reported as skipped otherwise. Frontend: `npm ci`, `npm run lint`, `npm run typecheck`, `npm test`, `npm run build`, and `npm audit`. Also run `git diff --check` and scan tracked/current files for secrets without printing secret values.
