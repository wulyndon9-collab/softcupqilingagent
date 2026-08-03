# API Reference

Base URL for local development:

```text
http://localhost:8088
```

All examples use JSON unless noted otherwise.

## Health

### GET `/actuator/health`

Checks whether the Spring Boot application is running.

Example:

```powershell
Invoke-RestMethod "http://localhost:8088/actuator/health"
```

## System status

### GET `/api/system/status`

Returns console-oriented backend status, including registered tools, approval counts, audit trace count, RAG mode, active profiles, and runtime metadata.

Response highlights:

```json
{
  "status": "UP",
  "serviceName": "QilingOS SafeOps Agent",
  "version": "0.1.0-SNAPSHOT",
  "activeProfiles": [],
  "agent": {
    "status": "ONLINE",
    "registeredToolCount": 3
  },
  "approvals": {
    "total": 1,
    "pending": 1,
    "highRiskPending": 1
  },
  "audit": {
    "traceCount": 4,
    "integrityMode": "ENABLED"
  },
  "rag": {
    "enabled": false,
    "retrieverMode": "keyword",
    "vectorStoreProvider": "in-memory"
  }
}
```

### GET `/api/system/metrics`

Returns payload-free dashboard aggregates for the latest 24-hour UTC window:

```json
{
  "generatedAt": "2026-07-12T10:00:00Z",
  "windowHours": 24,
  "operationTrend": [{ "hour": "10", "count": 2 }],
  "riskDistribution": { "LOW": 0, "MEDIUM": 1, "HIGH": 1, "CRITICAL": 0 },
  "approvalStatusDistribution": { "PENDING": 1, "APPROVED": 0, "REJECTED": 0, "CONSUMED": 1, "EXPIRED": 0 },
  "verification": { "total": 1, "successful": 1, "failed": 0, "successRate": 1.0 },
  "auditTraceCount": 2,
  "ragRetrievalCount": 1
}
```

Counts are derived from the current approval and audit repositories. The endpoint does not expose audit payloads, canonical arguments, API keys, or provider tokens.

## Planner runtime

### GET `/api/system/planner`

Returns non-secret evidence about the currently bound planner and the configured real provider:

```json
{
  "activeMode": "DEMO",
  "activePlanner": "RULE",
  "activeProvider": "safeops-deterministic",
  "activeModel": "rule-planner-v1",
  "generation": 1,
  "changedAt": "2026-07-17T00:00:00Z",
  "changedBy": "startup",
  "switchAllowed": true,
  "availableModes": ["DEMO", "REAL_LLM"],
  "realModeReady": true,
  "realProvider": "openai-compatible",
  "realModel": "ops-planner-v1",
  "realBaseUrlHost": "provider.example.com",
  "apiKeyConfigured": true,
  "realModeUnavailableReason": ""
}
```

`realModeReady` means the server-side configuration is structurally valid. Provider reachability and response validity are checked by the activation preflight. The response returns only the provider host and `apiKeyConfigured`; it never returns an API key, authorization header, or full secret material.

### PUT `/api/system/planner`

Requires `MANAGE_AGENT_CONFIGURATION` (`ADMIN` in the demo profile).

```json
{
  "mode": "REAL_LLM"
}
```

The backend calls the real provider for a planning-only preflight, validates the returned plan, and publishes a new immutable planner binding only after success. A successful mode change increments `generation`. Requesting the already-active mode is idempotent and leaves `generation` unchanged. Any failed configuration check, upstream call, or plan validation leaves the previous mode and generation active.

Errors are typed: local configuration/state conflicts use `400` or `409`; provider rate limits use `429`; upstream failures use `502`; timeouts use `504`. Audit records include `PLANNER_MODE_CHANGE_REQUESTED`, `PLANNER_MODE_CHANGED`, and `PLANNER_MODE_CHANGE_REJECTED`.

## Agent

### POST `/api/agent/chat`

Submits an operations request to the SafeOps Agent.

Request:

```json
{
  "message": "health check",
  "sessionId": "demo-session-1",
  "userId": "operator-1"
}
```

Response highlights:

```json
{
  "traceId": "...",
  "status": "SUCCESS",
  "answer": "...",
  "planning": {
    "mode": "REAL_LLM",
    "planner": "LLM",
    "provider": "openai-compatible",
    "model": "ops-planner-v1",
    "generation": 2
  },
  "steps": [
    {
      "stepId": "step-1",
      "toolName": "get_system_load",
      "decision": "ALLOW",
      "executed": true,
      "executionResult": {},
      "verificationResult": {}
    }
  ],
  "startedAt": "...",
  "endedAt": "..."
}
```

Important statuses:

| Status | Meaning |
| --- | --- |
| `SUCCESS` | The request completed and verification passed. |
| `WAITING_APPROVAL` | A high-risk action was blocked until approval. |
| `VERIFICATION_FAILED` | The command ran but post-check verification failed. |
| `BLOCKED` | Intent or policy rejected the request before a permitted execution. |
| `PLANNING_FAILED` | Planning failed closed; no plan or tool execution is reported as successful. |

## Approvals

### GET `/api/approvals`

Lists installation-wide approval records visible to an actor with the required permission, ordered by newest first. Query parameters are
`page` (zero-based, default `0`) and `size` (default `50`, maximum `200`).

Response envelope and item:

```json
{
  "page": 0,
  "size": 50,
  "totalItems": 1,
  "totalPages": 1,
  "items": [{
  "approvalId": "approval-xxx",
  "traceId": "trace-xxx",
  "stepId": "step-1",
  "requesterId": "operator-1",
  "toolName": "restart_service",
  "serviceName": "nginx",
  "riskLevel": "HIGH",
  "status": "PENDING",
  "reason": "requires approval",
  "actionHash": "...",
  "createdAt": "...",
  "expiresAt": "...",
  "decidedAt": null,
  "decidedBy": ""
  }]
}
```

### GET `/api/approvals/{approvalId}`

Returns one approval with canonical arguments.

### POST `/api/approvals/approve`

Approves a pending high-risk action and creates a time-limited execution lease.

Request:

```json
{
  "approvalId": "approval-xxx"
}
```

Response:

```json
{
  "approvalId": "approval-xxx",
  "status": "APPROVED",
  "leaseId": "lease-xxx",
  "actionHash": "...",
  "leaseExpiresAt": "..."
}
```

### POST `/api/approvals/reject`

Rejects a pending approval.

Request:

```json
{
  "approvalId": "approval-xxx"
}
```

Response:

```json
{
  "approvalId": "approval-xxx",
  "status": "REJECTED",
  "leaseId": "none",
  "actionHash": "...",
  "leaseExpiresAt": "none"
}
```

### POST `/api/approvals/execute`

Persists a globally idempotent `PENDING` execution and returns HTTP `202`; a separately schedulable worker
claims it with database compare-and-set/`SKIP LOCKED`. Send a stable `Idempotency-Key` header; replay
returns the same execution instead of creating another job. If omitted, the lease ID is the key.

Request:

```json
{
  "leaseId": "lease-xxx",
  "toolName": "restart_service",
  "arguments": {
    "serviceName": "nginx"
  }
}
```

Response:

```json
{
  "executionId": "execution-xxx",
  "status": "PENDING",
  "executionSuccess": null,
  "verified": null,
  "duplicate": false
}
```

### GET `/api/executions/{executionId}`

Returns execution state to actors with `VIEW_EXECUTION`. Canonical arguments are not
returned by this endpoint.

### POST `/api/executions/{executionId}/cancel`

Requires `CANCEL_EXECUTION` and a 3–500 character `reason`. A queued/claimed job becomes `CANCELLED`.
A running job cannot be honestly declared cancelled by the local backend, so it becomes
`RECOVERY_REQUIRED` pending external reconciliation. Recovery confirmation is rejected until the
retained worker-lock quarantine expires, preventing an administrator from closing work that may
still be producing a side effect.

### POST `/api/executions/{executionId}/recover`

Only a human actor with `RECOVER_EXECUTION` may resolve `RECOVERY_REQUIRED`. Allowed resolutions are
`CONFIRMED_SUCCEEDED`, `CONFIRMED_FAILED`, and `CONFIRMED_CANCELLED`. This is an operator attestation;
`verified` remains `false` because deterministic verification was not rerun.

## Audit

### GET `/api/audit/traces`

Lists installation-wide audit traces in the same `{items,page,size,totalItems,totalPages}` envelope.
`page` defaults to `0`; `size` defaults to `50` and is capped at `200`.

```powershell
Invoke-RestMethod "http://localhost:8088/api/audit/traces"
```

### GET `/api/audit/traces/{traceId}`

Gets one trace by ID.

### GET `/api/audit/traces/{traceId}/integrity`

Checks hash-chain integrity for one trace.

Response fields depend on `AuditIntegrityResult`, but the result indicates whether the trace is intact and where any mismatch is found.

## RAG status

### GET `/api/rag/status`

Returns RAG configuration safe for UI display. Secret fields such as API keys and tokens are never returned.

```json
{
  "enabled": false,
  "retrieverMode": "keyword",
  "embeddingProvider": "deterministic",
  "embeddingModel": "",
  "vectorStoreProvider": "in-memory",
  "milvusUri": "",
  "milvusCollection": "",
  "milvusDimension": 0,
  "milvusMetricType": "cosine",
  "milvusIndexType": "autoindex",
  "maxResults": 5
}
```

### GET `/api/rag/stats`

Returns vector store statistics. In-memory vector store exposes exact record count; external providers may return `vectorRecordCountStatus = "unknown"`.

```json
{
  "vectorStoreProvider": "in-memory",
  "collection": "",
  "vectorRecordCount": 0,
  "vectorRecordCountStatus": "known",
  "indexParameters": {
    "hnswM": 16,
    "hnswEfConstruction": 200,
    "hnswEf": 64,
    "ivfFlatNlist": 128,
    "ivfFlatNprobe": 16
  }
}
```

## RAG Knowledge

### POST `/api/rag/knowledge/ingest`

Ingests knowledge documents into the configured retriever/vector store.

Request:

```json
{
  "documents": [
    {
      "knowledgeId": "qiling-nginx-ops",
      "sourceType": "demo",
      "title": "QilingOS Nginx 运维处置手册",
      "content": "...",
      "metadata": {
        "domain": "nginx",
        "os": "qiling"
      }
    }
  ]
}
```

Response:

```json
{
  "traceId": "...",
  "documentCount": 1,
  "chunkCount": 3,
  "knowledgeIds": ["qiling-nginx-ops"],
  "chunkIds": ["..."]
}
```

### GET `/api/rag/knowledge/search?q={query}&maxResults={n}`

Searches knowledge context.

Example:

```powershell
Invoke-RestMethod "http://localhost:8088/api/rag/knowledge/search?q=nginx%20restart&maxResults=5"
```

Response:

```json
{
  "query": "nginx restart",
  "maxResults": 5,
  "resultCount": 1,
  "results": [
    {
      "knowledgeId": "qiling-nginx-ops",
      "sourceType": "demo",
      "title": "QilingOS Nginx 运维处置手册",
      "snippet": "...",
      "score": 0.92,
      "lastUpdatedAt": "...",
      "metadata": {}
    }
  ]
}
```

## Tools

The project also exposes a tool controller. Use it for discovery in UI integrations after checking `ToolController` for the current response shape.

## Error handling

Validation errors return `400` with a structured error payload. Common causes:

- Blank `message` in `/api/agent/chat`.
- Missing `approvalId`.
- Empty `documents` during RAG ingestion.
- `maxResults` outside `1..20`.
- Approval/audit `size` outside `1..200`.
- Planner messages over 20,000 characters or RAG queries over 2,000 characters.

High-cost endpoints have actor/client-address limits. A rejected request returns `429`, error
code `RATE_LIMITED`, and `Retry-After`. The built-in limiter is single-process only; production mode
requires a distributed `ApiRateLimiter` adapter.
