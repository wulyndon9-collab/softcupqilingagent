# QilingOS SafeOps Agent

[![Java CI](https://github.com/CHINAITENGINEER/softcupqilingagent/actions/workflows/java-ci.yml/badge.svg)](https://github.com/CHINAITENGINEER/softcupqilingagent/actions/workflows/java-ci.yml)
[![Web Console CI](https://github.com/CHINAITENGINEER/softcupqilingagent/actions/workflows/web-console-ci.yml/badge.svg)](https://github.com/CHINAITENGINEER/softcupqilingagent/actions/workflows/web-console-ci.yml)
[![Milvus RAG integration](https://github.com/CHINAITENGINEER/softcupqilingagent/actions/workflows/milvus-integration.yml/badge.svg)](https://github.com/CHINAITENGINEER/softcupqilingagent/actions/workflows/milvus-integration.yml)

QilingOS SafeOps Agent is a Spring Boot based intelligent operations agent for safe, auditable, and approval-aware system operations. It includes rule-based planning, OpenAI-compatible LLM planning, policy checks, approval workflow, audit trace, verification, and RAG knowledge retrieval with Milvus vector store support.

## SafeOps Console

The repository includes a modern React + TypeScript security-operations command center in [`web/`](web/). It provides an Agent Chat experience, approval center, audit hash-chain viewer, RAG/Milvus knowledge console, and system connection settings. Read-only dashboard pages may show clearly marked sample data when the backend is unavailable; Agent Chat and planner switching fail closed and never manufacture a successful plan or execution.

The Console is engineered as a portfolio-grade frontend: route-level code splitting, typed API adapters, reusable safety-domain components, responsive command-center UI, and independent Web Console CI-ready build/lint/typecheck commands.

```powershell
cd web
npm ci
npm test
npm run dev
```

See [`web/README.md`](web/README.md) for integration, demo mode, build, and preview instructions.

<!-- SafeOps Console screenshot placeholder: add `docs/images/safeops-console-overview.png` after UI capture. -->

## Features

- Safe agent orchestration for read-only and risky operations.
- Tool policy engine with risk level, permission, argument schema, and dangerous intent checks.
- Approval workflow for high-risk actions such as service restart.
- Audit trace with hash-chain integrity support.
- Rule-based, fake LLM, and OpenAI-compatible LLM planner modes.
- Atomic runtime switching between deterministic `DEMO` planning and a real external `REAL_LLM` planner, with planning-only preflight and per-request generation evidence.
- RAG knowledge ingestion and search APIs.
- In-memory vector store for local tests and demos.
- Milvus vector store with configurable `autoindex`, `hnsw`, and `ivf-flat` index types.
- Real Milvus HNSW and IVF_FLAT integration tests.
- MCP Java SDK 2.0.0 server with production Streamable HTTP and controlled local stdio profiles.
- Eight fixed-argv OS inspection plugins covering process, network, logs, services, resources, filesystems,
  containers, and host security; a signed-response validating remote executor gateway; and approval-gated
  persistent service restart execution.
- Deterministic Schema, Intent, Tool Argument, Policy, Approval, Restricted Executor, Verifier, and Audit chain.

## Tech stack

- Java 21
- Spring Boot 3.3.5
- Maven
- H2 / PostgreSQL-compatible schema migration with Flyway
- Milvus Java SDK 2.5.10
- GitHub Actions CI

## Repository layout

```text
src/main/java/com/cup/opsagent
  agent/       Agent orchestration and response model
  api/         REST controllers and API error handling
  approval/   Approval records, repository, and execution lease
  audit/      Audit trace and integrity verification
  auth/       Actor and role/permission model
  executor/   Command template registry and safe command runner
  planner/    Rule-based and LLM-based planning
  rag/        RAG domain model, embedding clients, vector stores, Milvus adapter
  safety/     Policy engine and argument validation
  tool/       Built-in operations tools
  verifier/   Execution verification

docs/         Design notes and teaching materials
.github/      Java CI and Milvus integration workflows
deploy/       Linux deployment helpers
```

## Prerequisites

- JDK 21
- Maven 3.9+
- Docker Desktop or Docker Engine, only required for local Milvus tests

Check versions:

```powershell
java -version
mvn -version
docker --version
```

## Build and test

Run the default test suite:

```powershell
mvn test
```

Default tests do not require Milvus. Real Milvus integration tests are skipped unless explicitly enabled.

Run one focused test class:

```powershell
mvn "-Dtest=AgentControllerWebTest" test
```

## Run locally

Start the application with default settings:

```powershell
mvn spring-boot:run
```

Default port is defined in `src/main/resources/application.properties`.

RAG is disabled by default:

```properties
ops-agent.rag.enabled=false
```

## Planner runtime modes

`DEMO` and `REAL_LLM` are planner modes, not deployment profiles.

- `DEMO` uses deterministic, offline-capable planning for stable judging and recovery.
- `REAL_LLM` uses a real OpenAI-compatible `/chat/completions` provider to generate candidate plans.
- Both modes keep Schema, Intent Safety, Policy, Approval, Restricted Executor, Verifier, and Audit under deterministic server control.
- Each request captures one immutable planner `generation`; an in-flight request never changes planner midway.
- Activating `REAL_LLM` performs a planning-only provider preflight before one atomic binding swap. Failure leaves the previous mode and generation active.
- API keys are read only from backend environment or secret management and are never returned to the browser.

Runtime switching is enabled by the `demo` profile and forcibly disabled whenever `prod` is active. To test a real provider locally:

```powershell
$env:SAFEOPS_LLM_PROVIDER="openai-compatible"
$env:SAFEOPS_LLM_BASE_URL="https://provider.example.com/v1"
$env:SAFEOPS_LLM_MODEL="<model-name>"
$env:SAFEOPS_LLM_API_KEY="<from-secret-manager>"
# Optional provider compatibility switches:
$env:SAFEOPS_LLM_THINKING_MODE="disabled" # enabled, disabled, or empty
$env:SAFEOPS_LLM_RESPONSE_FORMAT_JSON_OBJECT="true" # false if unsupported
.\scripts\start-demo.ps1 -SkipMilvus
# Open System Settings, verify provider/model/key state, then select REAL_LLM.
Remove-Item Env:SAFEOPS_LLM_API_KEY
```

The compatibility layer ignores additive provider envelope fields such as
request IDs, token usage, finish reasons, and reasoning metadata. It accepts
text returned as a string, text-part array, or legacy `choice.text`, and it
normalizes a single JSON code fence before applying the strict SafeOps plan
schema. Unknown plan fields, unregistered tools, and unsupported tool arguments
remain fail-closed because they affect execution safety.

## Start local Milvus

Start the same standalone Milvus stack used by the integration workflow:

```powershell
docker compose -f docker-compose.milvus.yml up -d
docker compose -f docker-compose.milvus.yml ps
```

The compose stack includes:

```text
quay.io/coreos/etcd:v3.5.5
minio/minio:RELEASE.2023-03-20T20-16-18Z
milvusdb/milvus:v2.4.13
```

After Milvus starts, verify:

```powershell
Invoke-WebRequest "http://localhost:9091/healthz" -UseBasicParsing
Test-NetConnection localhost -Port 19530
```

Expected TCP result:

```text
TcpTestSucceeded : True
```

Stop the stack:

```powershell
docker compose -f docker-compose.milvus.yml down
```

Remove local Milvus data volumes when you need a clean demo environment:

```powershell
docker compose -f docker-compose.milvus.yml down -v
```

## RAG + Milvus configuration

A safe environment template is provided:

```text
.env.example
```

Copy it for local use if needed, but do not commit `.env` files:

```powershell
Copy-Item .env.example .env
```

Spring Boot reads OS environment variables. Import values into your shell before starting the application or running tests.

Important Milvus variables:

```powershell
$env:SAFEOPS_RAG_MILVUS_URI="http://localhost:19530"
$env:SAFEOPS_RAG_MILVUS_COLLECTION="safeops_knowledge"
$env:SAFEOPS_RAG_MILVUS_DIMENSION="1536"
$env:SAFEOPS_RAG_MILVUS_METRIC_TYPE="cosine"
$env:SAFEOPS_RAG_MILVUS_INDEX_TYPE="hnsw"
$env:SAFEOPS_RAG_MILVUS_AUTO_CREATE_COLLECTION="true"
$env:SAFEOPS_RAG_MILVUS_AUTO_LOAD_COLLECTION="true"
```

Start with the Milvus profile:

```powershell
mvn spring-boot:run "-Dspring-boot.run.profiles=rag-milvus"
```

### HNSW parameters

```powershell
$env:SAFEOPS_RAG_MILVUS_INDEX_TYPE="hnsw"
$env:SAFEOPS_RAG_MILVUS_HNSW_M="16"
$env:SAFEOPS_RAG_MILVUS_HNSW_EF_CONSTRUCTION="200"
$env:SAFEOPS_RAG_MILVUS_HNSW_EF="64"
```

### IVF_FLAT parameters

```powershell
$env:SAFEOPS_RAG_MILVUS_INDEX_TYPE="ivf-flat"
$env:SAFEOPS_RAG_MILVUS_IVF_FLAT_NLIST="128"
$env:SAFEOPS_RAG_MILVUS_IVF_FLAT_NPROBE="16"
```

## Real Milvus integration tests

Run HNSW integration test:

```powershell
$env:SAFEOPS_RAG_MILVUS_IT="true"
$env:SAFEOPS_RAG_MILVUS_URI="http://localhost:19530"
mvn "-Dtest=RagMilvusKnowledgeIntegrationTest" test
```

Run IVF_FLAT integration test:

```powershell
$env:SAFEOPS_RAG_MILVUS_IVF_FLAT_IT="true"
$env:SAFEOPS_RAG_MILVUS_URI="http://localhost:19530"
mvn "-Dtest=RagMilvusIvfFlatKnowledgeIntegrationTest" test
```

Run both:

```powershell
$env:SAFEOPS_RAG_MILVUS_IT="true"
$env:SAFEOPS_RAG_MILVUS_IVF_FLAT_IT="true"
$env:SAFEOPS_RAG_MILVUS_URI="http://localhost:19530"
mvn "-Dtest=RagMilvusKnowledgeIntegrationTest,RagMilvusIvfFlatKnowledgeIntegrationTest" test
```

By default, integration tests use temporary collections and clean them up. To keep collections for debugging:

```powershell
$env:SAFEOPS_RAG_MILVUS_KEEP_COLLECTION="true"
```

## Demo assets

Demo knowledge documents are provided under:

```text
demo/knowledge/
```

They cover:

- QilingOS Nginx operations.
- System load inspection.
- Milvus RAG troubleshooting.

A Chinese presentation and recording script is available at:

```text
docs/demo-script-zh.md
```

## CI workflows

### Java CI

Workflow:

```text
.github/workflows/java-ci.yml
```

Triggers:

```text
push to main
pull_request to main
```

Command (real PostgreSQL Testcontainers concurrency tests run when Docker is available):

```bash
mvn -B verify
```

### Milvus RAG integration

Workflow:

```text
.github/workflows/milvus-integration.yml
```

Triggers:

```text
manual workflow_dispatch
weekly schedule: UTC Saturday 18:30, Beijing time Sunday 02:30
```

This workflow starts temporary etcd, MinIO, and Milvus containers, then runs the real HNSW and IVF_FLAT integration tests.

## Production JWT authentication

The default profile retains header-based actors strictly for local demos. Production deployments must activate all three fail-closed profiles and configure a trusted OIDC issuer, audience, PostgreSQL credentials, and audit signing key:

```powershell
$env:SPRING_PROFILES_ACTIVE="prod,jwt-auth,postgres"
$env:SAFEOPS_PLANNER_MODE="llm"
$env:SAFEOPS_PLANNER_RUNTIME_SWITCH_ENABLED="false"
$env:SAFEOPS_LLM_PROVIDER="openai-compatible"
$env:SAFEOPS_LLM_BASE_URL="https://provider.example.com/v1"
$env:SAFEOPS_LLM_MODEL="<approved-model>"
$env:SAFEOPS_LLM_API_KEY="<from-secret-store>"
$env:SAFEOPS_AUTH_ISSUER_URI="https://identity.example.com/realms/safeops"
$env:SAFEOPS_AUTH_AUDIENCE="safeops-api"
$env:SAFEOPS_POSTGRES_URL="jdbc:postgresql://db.example.internal:5432/safeops"
$env:SAFEOPS_POSTGRES_USER="safeops_app"
$env:SAFEOPS_POSTGRES_PASSWORD="<from-secret-store>"
$env:SAFEOPS_AUDIT_KEY_PROVIDER="file"
$env:SAFEOPS_AUDIT_CURRENT_KEY_ID="audit-2026-01"
$env:SAFEOPS_AUDIT_KEY_DIRECTORY="C:\safeops-secrets\audit"
$env:SAFEOPS_RATE_LIMIT_MODE="distributed"
```

For MCP production access, add `mcp-http` to the active profiles, include `safeops-mcp` in the trusted JWT
audiences, and configure an explicit non-loopback Host allowlist. Production also requires deployment-provided
`RemoteExecutionClient`, distributed rate-limit, and immutable audit-anchor adapters; the stock application does
not pretend these external trust boundaries exist. Local stdio is never accepted with `prod`.

See [`docs/mcp-operations.md`](docs/mcp-operations.md) for the protocol surface, OS tools, security chain,
resources, Inspector commands, and Codex/generic MCP Host examples.

The audit directory contains `<key-id>.key` files with Base64-encoded keys of at least 32 bytes. Keep historical files read-only, use a new key ID for rotation, and perform a controlled restart after changing `SAFEOPS_AUDIT_CURRENT_KEY_ID`; never overwrite old key material under the same ID. Linux rejects files readable by other users or writable/executable by the group. A Vault Agent, CSI driver, or container secret mount can populate this directory without placing key bytes in process environment variables.

Production provider, model, or API-key changes also require a controlled process restart. The runtime switch is intentionally disabled under `prod` and is not a credential-reload mechanism.

With `jwt-auth`, all `/api/**` endpoints require a verified Bearer JWT. Issuer, audience, signature, expiry, and not-before are validated. Actor identity, roles, and permissions are derived from configurable verified claims; client-supplied `X-Actor-*` headers are ignored. The application runs as one installation-wide security domain. `prod` refuses to start with demo auth, H2, a fake LLM, HTTP issuer, blank audience, weak database credentials, local audit key/anchor providers, missing database timeouts, or an in-memory rate limiter. The deployment must provide distributed `ApiRateLimiter` and immutable `AuditAnchorPublisher` beans. See [`docs/production-readiness.md`](docs/production-readiness.md), [`docs/operations.md`](docs/operations.md), [`docs/database-migrations.md`](docs/database-migrations.md), and [`docker-compose.production.example.yml`](docker-compose.production.example.yml).

## Secrets and safety

Never commit real credentials. These values must be stored in environment variables or CI secret management:

```text
SAFEOPS_RAG_MILVUS_TOKEN
SAFEOPS_RAG_EMBEDDING_API_KEY
SAFEOPS_LLM_API_KEY
```

Ignored local files include:

```text
.env
.env.local
.env.*.local
target/
release-staging/
*.tar.gz
```

RAG knowledge is treated as untrusted context. It must not bypass:

```text
LlmPlanValidator
PolicyEngine
Approval
Verifier
AuditTrace
```

Milvus SDK usage is guarded by an architecture test so business packages do not directly depend on `io.milvus`.

## Demo deployment

The default configuration is a zero-secret local demo: rule planner, deterministic embeddings, in-memory vector store, and H2. No API key is required for tests or this mode.

Start directly on Windows:

```powershell
.\scripts\start-demo.ps1 -SkipMilvus
```

Stop processes started by the script:

```powershell
.\scripts\stop-demo.ps1
```

Build and run the containerized demo from a clean checkout:

```powershell
docker compose -f docker-compose.demo.yml up --build
```

The console uses same-origin `/api` and `/actuator` requests by default, allowing both Vite and Nginx to proxy backend traffic without requiring permissive CORS. The local console identity headers are for demonstration only; production must derive roles and permissions from a trusted authentication boundary rather than browser-provided headers.

Open `http://localhost:8080`. The backend is exposed on `http://localhost:8088`. Real LLM and embedding credentials must be injected only through backend environment variables such as `SAFEOPS_LLM_API_KEY` and `SAFEOPS_RAG_EMBEDDING_API_KEY`; never expose them through `VITE_*` variables or commit them to the repository. Milvus remains optional and is configured through the existing `rag-milvus` profile and `SAFEOPS_RAG_*` environment variables.

## Documentation

Project-level documentation:

```text
docs/competition-project-zh.md
docs/demo-script-zh.md
docs/architecture.md
docs/api.md
docs/security-model.md
docs/mcp-operations.md
docs/roadmap.md
```

比赛申报、PPT 提炼和答辩可先阅读 [`docs/competition-project-zh.md`](docs/competition-project-zh.md)，现场演示按 [`docs/demo-script-zh.md`](docs/demo-script-zh.md) 执行。

Main RAG implementation and operations notes:

```text
docs/teaching/chapter-16-rag-knowledge-context/06-implementation-plan.md
```

Related teaching materials are under:

```text
docs/teaching/
```

## Current status

- Default Java CI passes on GitHub Actions.
- Real Milvus HNSW and IVF_FLAT integration workflow passes on GitHub Actions.
- Local default test suite passes with real Milvus tests skipped by default.
- MCP Streamable HTTP A/B/C tests, a real stdio subprocess smoke test, and MCP Inspector smoke calls are included.
