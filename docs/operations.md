# Operations, observability, and recovery

This runbook describes signals implemented by the repository. Thresholds and SLOs below are launch candidates, not measured capacity claims. Validate them with production-shaped load and failure tests before enabling paging.

## Endpoints and access

- `/actuator/health/liveness` checks whether the process should be restarted. It intentionally does not depend on PostgreSQL, Milvus, or an LLM provider.
- `/actuator/health/readiness` includes Spring readiness and normal health contributors such as the database. A failing dependency must remove the instance from traffic without causing a restart loop.
- `/actuator/prometheus` is exposed by `prod`. Under `jwt-auth` it requires a verified JWT with the Spring authority `SCOPE_metrics.read`; network policy should additionally restrict it to the monitoring plane.
- Health details are suppressed in production. Request IDs are returned as `X-Request-Id` and placed in MDC, but secrets and business arguments must not be logged.

## Signal dictionary

Spring Boot supplies `http.server.requests`, JVM, process, datasource, and Hikari metrics. SafeOps adds only bounded labels:

| Metric | Labels | Meaning |
| --- | --- | --- |
| `safeops.authentication.events` | `outcome` | JSON 401/403 security responses. |
| `safeops.approval.requests` | none | Persisted approval requests. |
| `safeops.approval.decisions` | `decision`, `outcome` | Approve/reject success and atomic conflicts. |
| `safeops.lease.consumptions` | `outcome` | Lease consumption success/conflict. |
| `safeops.execution.requests` | `outcome` | New versus idempotent duplicate submissions. |
| `safeops.execution.claims` | none | Worker claims. |
| `safeops.execution.duration` | `status` | Worker execution latency through persisted terminal/recovery state. |
| `safeops.execution.records` | `status` | Current persisted queue/state counts. |
| `safeops.execution.worker.cycles` | `cycle`, `outcome` | Poll and recovery scan health. |
| `safeops.execution.worker.recovered` | `cycle` | Expired locks moved to retry/manual recovery. |
| `safeops.audit.integrity.checks` | `outcome` | Valid, invalid, or missing trace checks. |
| `safeops.audit.anchor.publications` | `outcome` | External chain-head publication success/failure. |
| `safeops.audit.anchor.pending` | none | Trace heads not yet acknowledged by the external publisher. |
| `safeops.rag.retrieval.duration` | `outcome` | RAG latency and result status. |

Identifiers such as actor, trace, request, approval, and execution are deliberately absent from metric labels to prevent cardinality and information disclosure. Correlate an individual incident through authorized audit records and request IDs.

## Provisional SLOs and capacity gates

Before production, execute a 24-hour production-shaped soak test and failure drills. Record hardware, worker count, database size, RAG provider, command mix, and percentiles. Until that report exists, capacity is **unknown**.

Candidate objectives after measurement:

- authenticated API availability: 99.9% over 30 days, excluding valid 4xx and approved maintenance;
- approval API p95 latency below 500 ms at the established arrival rate;
- execution queue p95 wait below 30 seconds for supported workload classes;
- audit persistence success at least 99.99%, with any integrity failure paging immediately;
- recovery-required executions acknowledged within 15 minutes and resolved under the incident policy.

Do not use `/api/system/metrics` as a monitoring backend; it is a bounded console summary. Prometheus is the operational source.

## Planner runtime operations

Runtime planner switching is available only outside `prod`.

1. Read `GET /api/system/planner` and verify `switchAllowed=true`, `realModeReady=true`, `apiKeyConfigured=true`, and the expected `realProvider`, `realModel`, and `realBaseUrlHost`.
2. As an actor with `MANAGE_AGENT_CONFIGURATION`, send `PUT /api/system/planner` with `{"mode":"REAL_LLM"}`.
3. Confirm that `activeMode=REAL_LLM` and `generation` increased. Submit one read-only Agent Chat request and verify the response `planning.mode`, `provider`, `model`, and `generation`.
4. Review the audit trace for `PLANNER_MODE_CHANGE_REQUESTED`, `PLANNER_MODE_CHANGED`, and the related `LLM_PLANNING_*` events.

Activation uses a planning-only provider preflight. Missing configuration returns a controlled local error; rate limit, upstream failure, and timeout errors are mapped to typed `429`, `502`, and `504` responses. In every failure case, the previous mode and generation stay active.

An in-flight request retains the immutable planner generation it captured. If a provider later fails, planning fails closed and no tool is reported as executed. The service does not silently fall back. In the demo profile an administrator may explicitly switch to `DEMO`; production requires an approved configuration change and controlled restart.

For key rotation:

- inject keys only through the process environment, a mounted secret, or a secret manager;
- never place a key in the UI, URL, command arguments, source package, or audit payload;
- restart after changing provider, model, base URL, or key because provider clients are constructed at process startup;
- verify that `/api/system/planner` exposes only `apiKeyConfigured`, never the key itself.

## Incident procedures

### Audit integrity failure

1. Freeze new high-risk execution and preserve database/application evidence.
2. Do not repair, delete, reorder, or re-sign events in place. Verify the affected trace with the dedicated integrity API.
3. Compare database backups and any external anchor. The current repository still requires an external anchor publisher before this comparison is authoritative.
4. Rotate signing material only after evidence capture; retain historical verification keys.

### Audit anchor publication failure

1. Stop deleting or rotating any historical key/backup evidence. Check `safeops.audit.anchor.pending`, publisher health, destination authentication, and network policy.
2. Do not bypass the outbox or mark rows published manually. Claims expire after 30 seconds and failed records use bounded exponential retry.
3. The external implementation must treat `anchorId` idempotently and reject conflicting evidence. A crash after remote acceptance but before local acknowledgement may publish the same anchor again.
4. If the destination is unavailable long enough to breach policy, freeze high-risk execution. The local in-memory publisher is never acceptable evidence in production.

### Execution recovery required

1. Do not resubmit a non-idempotent command. Wait for the retained lock/quarantine to expire.
2. Inspect host/provider state, the execution record, and audit sequence. Determine whether the side effect happened.
3. A human with `RECOVER_EXECUTION` records one confirmed resolution and reason. `verified=false` remains evidence that deterministic verification was not rerun.
4. If active cancellation is required, use a hardened remote executor implementation; the local backend cannot address a process by durable execution ID after process loss.

### Execution queue backlog

1. Check worker health, database saturation, lock waits, and recent provider/tool latency.
2. Scale only workers compatible with the same PostgreSQL queue; `FOR UPDATE SKIP LOCKED` protects claims.
3. Do not enable retries for non-idempotent uncertain work. Shed admission with 429/503 before exhausting the database or process limit.

### Worker cycle failures

1. After three consecutive cycle failures the `executionWorkerHealth` contributor reports `DOWN` in aggregate health.
2. Check PostgreSQL connectivity, Flyway state, lock timeout, and execution ownership. Error logs intentionally omit exception messages that might contain secrets.
3. Restart only after determining whether a running command can have produced an uncertain side effect.

### API error rate

1. Split 5xx by route/status without adding actor metric labels.
2. Correlate request IDs with sanitized logs; inspect database/provider saturation and recent deployment changes.
3. Stop state-changing traffic if audit persistence or authorization enforcement is implicated.

### Authentication failure spike

1. Compare issuer/JWKS health, token expiry, audience, clock skew, and source network patterns.
2. Never relax issuer, audience, signature, role, or permission validation to restore traffic.
3. Coordinate IdP remediation and use the stable JSON 401/403 codes to distinguish authentication from authorization.

### Database pool saturation

1. Inspect active/pending Hikari connections, slow statements, lock waits, and statement-timeout counts.
2. Reduce admission or worker concurrency before increasing pool size. A larger pool can overload PostgreSQL.
3. Validate indexes/query plans and preserve authorization checks. Never remove permission checks for performance.

## Disaster recovery gate

Production needs PostgreSQL PITR, a restore drill, Milvus backup/rebuild procedures, retained audit verification keys, and an immutable external audit anchor. Define RPO/RTO with the infrastructure owner. A release is not disaster-recovery ready until a clean environment restore passes Flyway validation, audit sampling, approval/lease consistency checks, and a controlled safe-retry execution.
