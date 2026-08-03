# QilingOS SafeOps Agent 技术架构

## 1. 架构目标

QilingOS SafeOps Agent 遵循一个核心原则：

> 大模型负责理解意图和生成候选计划，确定性的安全组件决定工具是否可见、参数是否有效、动作能否批准、由谁执行以及如何留下证据。

系统不是“LLM + Shell”，而是一个面向麒麟操作系统运维场景的安全执行控制面。

## 2. 总体架构

```mermaid
flowchart LR
    User[运维人员 / SafeOps Console] --> REST[REST API]
    Host[Cursor / Claude / Codex MCP Host] --> MCP[MCP Streamable HTTP / stdio]

    REST --> Identity[JWT / Actor / Role / Permission]
    MCP --> Identity
    Identity --> Agent[Agent Orchestrator]
    Identity --> MCPApp[MCP Application Service]

    Agent --> RAG[RAG Augmentor]
    RAG --> Milvus[Milvus / In-memory Vector Store]
    Agent --> Planner[Rule / OpenAI-compatible Planner]
    Planner --> Safety[Schema -> Intent -> Arguments -> Policy]
    MCPApp --> Registry[Tool Registry]
    MCPApp --> Safety

    Safety -->|DENY| Audit[Signed Audit Timeline]
    Safety -->|ALLOW read-only| Restricted[Restricted Executor]
    Safety -->|REQUIRE_APPROVAL| Approval[Approval Service]
    Approval --> Lease[One-time Execution Lease]
    Lease --> Job[Persistent Execution Job]
    Job --> Worker[Atomic Claim / Heartbeat Worker]
    Worker --> Remote[Remote Execution Boundary]
    Restricted --> Verify[Verifier]
    Remote --> Verify
    Verify --> Audit
    Audit --> Outbox[Durable Anchor Outbox]
    Outbox --> Anchor[External Immutable Anchor]
```

## 3. 唯一安全链

REST Agent 与 MCP 复用同一套领域安全体系：

```text
Verified identity
  -> Actor / Role / Scope / Permission
  -> Tool Registry and exposure allowlist
  -> JSON Schema Validation
  -> IntentSafetyValidator
  -> Tool Argument Validation
  -> Policy Engine
  -> Approval when required
  -> Action Hash and one-time Lease
  -> Persistent Execution Job
  -> Restricted or Remote Executor
  -> Verifier
  -> Signed Audit and Anchor Outbox
```

MCP 协议层只负责标准协议适配，不持有 `OpsTool` 或进程执行能力。架构测试扫描编译产物，保证协议 Adapter 不引用 `OpsTool`；所有主代码中的 `ProcessBuilder` 集中在单一可注入 Launcher 边界。

## 4. Tool 插件架构

Tool 不是一个裸 `execute()` 方法，而是 Schema 驱动的安全能力声明：

```text
name / version / title / description
inputSchema / outputSchema
riskLevel / requiredPermissions
readOnly / destructive / requiresApproval
idempotencyClass / supportedOperatingSystems
timeout / output limit / verifier
rollbackCapability / outputSensitivity
mcpExposed / enabled
```

安全默认值：

- `mcpExposed=false`，必须进入固定服务端 Allowlist。
- 输入 Schema 使用 `additionalProperties=false`。
- 风险、权限和审批要求只来自服务端定义。
- Registry 启动时拒绝重名、非法 Schema、缺失 Verifier 和危险暴露。

当前 MCP Allowlist 包含八个只读 OS 感知 Tool 和一个审批型服务重启 Tool：

```text
inspect_process
inspect_network
inspect_logs
inspect_services
inspect_resources
inspect_filesystem
inspect_containers
inspect_security
restart_service
```

## 5. OS 深度感知与执行隔离

```mermaid
flowchart LR
    Tool[OS Inspection Tool] --> Operation[Fixed Operation ID]
    Operation --> Catalog[Restricted Operation Catalog]
    Catalog --> Capability[OS Capability Detector]
    Capability --> Argv[Absolute executable + fixed argv]
    Argv --> Launcher[Bounded Process Launcher]
    Launcher --> Evidence[Structured Evidence]
    Evidence --> Verifier[Read-only Verifier]
```

`OperatingSystemCapabilityDetector` 检测发行版、systemd、`/proc`、当前账户和预定义命令绝对路径。系统不接受任意命令，只允许固定 Operation ID 与结构化参数。

五类感知能力：

- 进程：列表、详情、端口归属、进程树、开放文件。
- 网络：监听端口、连接、Socket Owner、网卡、路由和 DNS。
- 日志：服务日志、系统错误、启动错误和内核事件。
- 服务：状态、失败服务、依赖和属性。
- 资源：CPU、负载、内存、磁盘、inode 和挂载点。

执行边界包含绝对路径、固定 argv、受控环境、并发上限、超时、输出上限、秘密脱敏、子进程树终止和结构化 Evidence Hash。本地 Executor 主动拒绝特权动作；生产状态变更要求外部 Remote Executor 适配器。

## 6. MCP 架构

项目使用 MCP Java SDK 2.0.0，支持：

```text
initialize / notifications/initialized / ping
tools/list / tools/call
resources/list / resources/read
notifications/cancelled
```

Transport：

- `mcp-http`：Streamable HTTP、短期 JWT、独立 `safeops-mcp` audience，面向生产接入。
- `mcp-stdio`：仅用于同机受控开发；stdout 只输出协议帧，日志进入 stderr；`prod` 禁止 stdio。

只读调用路径：

```text
MCP -> Identity/Scope/Permission -> Schema/Intent/Arguments/Policy
    -> Restricted read-only Tool -> Verifier -> Evidence Resource -> Audit
```

状态变更路径：

```text
MCP -> Identity/Scope/Permission -> Schema/Intent/Arguments/Policy
    -> APPROVAL_REQUIRED -> Human Approval -> one-time Lease
    -> Persistent Execution -> QUEUED -> Worker -> Remote Executor -> Verifier
```

V8 持久化 MCP Invocation；V9 将其收敛为单安全域。幂等身份绑定 actor、session/request、Tool version、Canonical Arguments、Action Hash 和可选客户端幂等键，断线或重放不会重复创建审批和执行。

## 7. 意图安全

```mermaid
flowchart LR
    Request[LLM/MCP Tool Call] --> Schema[Schema Validation]
    Schema --> Intent[Intent Safety]
    Intent --> Arguments[Conditional Argument Validation]
    Arguments --> Policy[Policy Engine]
    Policy --> Result[ALLOW / APPROVAL / DENY]
```

`IntentSafetyValidator` 采用版本化确定性规则，覆盖递归删除、宽权限修改、磁盘破坏、提权、网络破坏、危险容器操作、间接 Shell、管道下载执行、路径穿越、NUL/换行、Unicode Bidi、符号链接和超长参数。风险只允许升高，模型判断不能覆盖确定性拒绝结果。

## 8. 审批与持久执行

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> CLAIMED: worker atomic claim
    PENDING --> CANCELLED: cancel before claim
    CLAIMED --> RUNNING
    RUNNING --> SUCCEEDED
    RUNNING --> VERIFICATION_FAILED
    RUNNING --> FAILED
    RUNNING --> RECOVERY_REQUIRED: non-idempotent uncertain result
    RECOVERY_REQUIRED --> SUCCEEDED: human confirms success
    RECOVERY_REQUIRED --> FAILED: human confirms failure
```

Approval、Lease 和 Execution 分离：

- Approval 证明人类同意某个 Action Hash。
- Lease 是短期、一次性的执行授权。
- Execution 是可持久恢复的任务状态机。

Worker 使用数据库原子 Claim、owner、过期时间和 Heartbeat。系统不声称宿主副作用严格恰好一次；不可幂等动作在副作用结果不确定时进入 `RECOVERY_REQUIRED`，禁止盲目重试。

## 9. 身份与授权边界

生产启用 `prod,jwt-auth,postgres,mcp-http`：

- JWT 校验签名、HTTPS issuer、audience、`exp` 和 `nbf`。
- Actor、Role 和 Permission 来自验证后的 Claims。
- 请求体、MCP 参数和 `X-Actor-*` 不能覆盖可信身份。
- Approval、Lease、Execution、Audit、RAG 和 MCP Invocation 共享一个安装级安全域，访问由 RBAC 和业务权限控制。
- 不存在和无权资源使用不可枚举的失败语义。

`ProductionConfigurationGuard` 对 demo auth、H2、fake LLM、本地执行、本地审计 Key/Anchor、stdio 和单机限流执行 fail-close。

## 10. 审计与外部见证

```mermaid
flowchart LR
    Event[Canonical Audit Event] --> HMAC[HMAC-SHA256 + keyId]
    Previous[previousHash] --> HMAC
    HMAC --> Chain[Append-only Sequence Chain]
    Chain --> Tx[Same DB Transaction]
    Tx --> Outbox[Latest Chain-head Outbox]
    Outbox --> Worker[Claim / Retry / Backoff]
    Worker --> External[Immutable External Publisher]
```

审计记录请求、上下文采集、规划、安全规则、Policy、审批、执行、验证、恢复、MCP Session/Tool/Resource 等阶段，但不保存或伪造模型私有 Chain-of-Thought。

HMAC 链用于发现事件篡改，V6 串行化并发 Append，V7 Outbox 可靠投递链头。没有部署真实外部不可变 Publisher 时，只能证明仓库内完整性校验和可靠投递机制，不能声称绝对抵抗 DBA 篡改。

## 11. RAG 架构

```mermaid
flowchart LR
    Knowledge[运维知识] --> Chunk[Chunking]
    Chunk --> Embed[Embedding]
    Embed --> Store[In-memory / Milvus]
    Query[Operator Query] --> Filter[Bounded Query]
    Filter --> Search[Vector / Keyword Search]
    Store --> Search
    Search --> Context[Bounded Untrusted Context]
    Context --> Planner[Planner]
    Planner --> Safety[Deterministic Safety Chain]
```

RAG 只提供上下文，不提供授权。无论知识库建议什么动作，都不能绕过 Schema、Intent、Policy、Approval、Executor、Verifier 和 Audit。

## 12. 可观测性与部署

- Micrometer/Prometheus 输出认证、审批、租约、执行、Worker、审计、Anchor 和 RAG 指标。
- 指标避免 actor、trace、execution 等高基数标签。
- 生产容器使用非 root、只读根目录、`no-new-privileges`、drop all capabilities、受限 `/tmp`，不挂载 Docker Socket。
- Flyway V1-V9 管理审批、执行、签名审计、Anchor Outbox 和 MCP Invocation；V9 移除历史分区列并恢复全局唯一性。
- CodeQL、依赖审查、Dependabot、Java CI、Web CI 和 Milvus 集成工作流组成供应链基础门禁。

## 13. 验收基线

2026-07-15 本地最终验收：

```text
mvn -B verify
528 tests / 0 failures / 0 errors / 6 skipped / BUILD SUCCESS

MCP Streamable HTTP E2E: 3/3
MCP stdio subprocess smoke: passed
Intent Safety: 17/17
Frontend lint/typecheck/Vitest/build: passed
npm audit: 0 vulnerabilities
Demo/Milvus/Production Compose syntax: passed
```

6 个 skipped 是需要 Docker/显式环境的 2 个 Milvus 测试、3 个 PostgreSQL 审批并发测试和 1 个 PostgreSQL MCP 并发测试，不能作为本机已通过证据。真实生产仍依赖部署方提供 Remote Executor、分布式 RateLimiter、KMS/Vault Key Provider、不可变 Anchor Publisher 与灾难恢复/压测证据。
