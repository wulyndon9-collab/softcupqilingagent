# Security Model

QilingOS SafeOps Agent is designed for safety-first operations automation.

## Core assumptions

1. User input is untrusted.
2. LLM output is untrusted.
3. RAG knowledge is untrusted context, not authorization.
4. Tools must be registered and validated before execution.
5. High-risk actions require explicit approval.
6. Execution results must be verified.
7. Every important decision must be auditable.

## Trust boundaries

```mermaid
flowchart LR
    User[User input]:::untrusted --> API[API validation]
    LLM[LLM / Planner output]:::untrusted --> Validator[Plan validator]
    RAG[RAG knowledge]:::untrusted --> Prompt[Context builder]
    Validator --> Policy[Policy engine]
    Prompt --> Policy
    Policy --> Approval[Approval]
    Policy --> Executor[Executor]
    Executor --> Verifier[Verifier]
    Verifier --> Audit[Audit]

    classDef untrusted fill:#7f1d1d,stroke:#ef4444,color:#fff;
```

## Authentication boundary

SafeOps provides two explicit authentication modes:

- The default development mode accepts `X-Actor-*` headers so local examples and offline demonstrations remain simple. These headers are untrusted and must not be exposed as a production identity boundary.
- The `jwt-auth` profile enables Spring Security OAuth2 Resource Server. Every `/api/**` request requires a verified Bearer JWT; `@CurrentActor` is built only from verified claims, and forged `X-Actor-*` headers are ignored.

Enable the production boundary with:

```text
SPRING_PROFILES_ACTIVE=prod,jwt-auth,postgres
SAFEOPS_AUTH_ISSUER_URI=https://identity.example.com/realms/safeops
SAFEOPS_AUTH_AUDIENCE=safeops-api
```

Supported actor claims:

```text
actor_id or preferred_username or sub
actor_type
roles
permissions
```

The issuer must sign tokens and publish standard OIDC discovery/JWK metadata. The health and info actuator endpoints remain public; application APIs require authentication.

## Defense layers

### 1. API validation

Request DTOs use Bean Validation constraints such as `@NotBlank`, `@NotEmpty`, `@Min`, and `@Max`. Invalid input is rejected before reaching business logic.

### 2. Tool registry

Only registered tools can be called. Tool definitions include:

- Name
- Description
- Input schema
- Risk level
- Read-only flag
- Approval requirement
- Permission requirement
- Timeout and output limit

### 3. Policy engine

The policy engine decides whether a tool call is allowed, denied, or requires approval.

Examples:

- Read-only system load check can be allowed.
- Service restart requires approval.
- Shell wrapper execution is denied by command runner safeguards.

### 4. Approval workflow

Approval records include action identity and action hash. Approval creates a time-limited lease. Execution must use the approved lease and matching action. Lease consumption is atomic in both repository implementations: PostgreSQL uses a conditional update and the in-memory implementation uses a per-key atomic computation. Concurrent attempts to consume the same lease allow only one caller to proceed.

### 5. Command execution safety

The command runner validates command templates and rejects denied shell wrappers such as:

```text
sh
bash
cmd.exe
powershell.exe
pwsh.exe
```

It also enforces:

- Timeouts
- Output limits
- Failure codes
- Process cleanup

### 6. Verification

Execution is not the final source of truth. Verifiers inspect the execution result and decide whether the operation is actually successful.

For read-only tools, the verifier requires successful execution and non-empty output.

### 7. Audit trace

Every major lifecycle event is recorded under an installation-wide trace. Version 2 events use a monotonically increasing sequence and HMAC-SHA256 over the trace, sequence, timestamp, event, payload, previous hash, schema, and key ID. JDBC appends perform a real trace-row version update and hold that write lock before reading the chain head, so concurrent application instances cannot sign the same sequence from stale snapshots. This detects mutation with the signing key kept outside the database, but it is not an external transparency log.

## RAG-specific controls

RAG knowledge is used only as context in the installation-wide security domain. Direct search and planner retrieval are permission guarded, bounded, and treated as untrusted planner context. They must not bypass:

```text
Plan validation
Policy engine
Approval workflow
Execution verification
Audit trace
```

A malicious knowledge document may suggest a dangerous command, but it cannot directly execute the command because tool calls still pass through deterministic policy controls.

## Secrets policy

Never commit real credentials.

Secret-like values must be provided by environment variables or CI secret management:

```text
SAFEOPS_RAG_MILVUS_TOKEN
SAFEOPS_RAG_EMBEDDING_API_KEY
```

Allowed in repository:

```text
.env.example with empty placeholders
```

Not allowed:

```text
.env
.env.local
.env.*.local
real API keys
tokens
private certificates
```

## CI safety

- Java CI runs default tests without real secrets.
- Milvus integration CI uses temporary local containers.
- The CI Milvus instance is unauthenticated but isolated inside the runner.
- No production secret is required for current workflows.

## Known limitations

- Demo mode deliberately accepts client-provided actor headers and must remain isolated from production traffic.
- JWT mode requires an external OIDC issuer; this repository does not issue user credentials.
- Audit HMAC chains detect database-only mutation. V7 durably queues privacy-reduced latest chain heads for idempotent external publication, but the repository does not ship an immutable destination adapter; an attacker who controls both PostgreSQL and signing keys can still rewrite history when no external acknowledgement exists.
- Execution records, idempotency keys, worker locks, heartbeats, and recovery states are persistent. They provide effectively-once API behavior and prevent automatic retry of uncertain non-idempotent work; no design can guarantee atomic exactly-once behavior across PostgreSQL and arbitrary host side effects.
- The API now persists and returns queued work before a separately configurable worker claims it. Queued cancellation and human-only recovery administration are implemented. The local backend cannot actively kill a running execution by execution ID; running cancellation therefore becomes `RECOVERY_REQUIRED`. The `RemoteExecutionClient` SPI still needs a hardened mTLS implementation.
- RAG currently uses one installation-wide corpus. Document/group/user-specific ACL expressions, deletion propagation, and expiry enforcement are not implemented.

## Security roadmap

- Supply production implementations of `AuditAnchorPublisher` and, where required, a native Vault/KMS `AuditKeyProvider`. Production rejects local substitutes and supports protected mounted secret files or deployment-supplied beans.
- Replace bounded offset pagination with a versioned cursor contract and add richer role-aware filters.
- Supply a distributed `ApiRateLimiter` implementation; production fails closed when only the local limiter is available.
- Add a remote executor with mTLS and host capability tokens.
- Add signed release artifacts.
- Add production deployment hardening guide.
