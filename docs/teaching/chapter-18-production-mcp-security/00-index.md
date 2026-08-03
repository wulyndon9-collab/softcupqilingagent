# 第十八章：生产化与 MCP 安全专项复盘

> 本章复盘本轮长任务真正落到仓库里的内容。
>
> 学习目标不是背类名，而是理解：一个能调用工具的 Agent，怎样演进为可审批、可恢复、可审计、可通过 MCP 接入的安全运维系统。

## 1. 两条工程主线

### 生产化主线

```text
不可信请求
  -> JWT 身份验证
  -> Actor / Role / Permission
  -> Schema 与安全策略
  -> 人工审批
  -> 一次性 Execution Lease
  -> 持久化 Execution Job
  -> Worker 原子领取
  -> 受限执行
  -> Verifier 验证
  -> HMAC 审计链
  -> Durable Outbox 外部锚定
```

### MCP 专项主线

```text
Cursor / Claude / MCP Host
  -> Streamable HTTP 或本地 stdio
  -> MCP Identity 与 Session
  -> tools/list 权限过滤
  -> tools/call
  -> Schema Validation
  -> IntentSafetyValidator
  -> Policy
  -> 只读工具：受限采集 + 验证 + 审计
  -> 状态变更：Approval -> Lease -> Execution Job -> Worker
```

核心结论：

```text
MCP 只是标准化能力入口，不是操作系统权限入口。
```

## 2. 推荐学习顺序

### 第一课：认证、授权与单安全域

重点源码：

```text
src/main/java/com/cup/opsagent/auth/JwtSecurityConfiguration.java
src/main/java/com/cup/opsagent/auth/JwtAudienceValidator.java
src/main/java/com/cup/opsagent/auth/ActorResolver.java
src/main/java/com/cup/opsagent/auth/ProductionConfigurationGuard.java
src/main/java/com/cup/opsagent/auth/Permission.java
src/main/java/com/cup/opsagent/auth/Permission.java
```

你要学会：

1. JWT 的签名、issuer、audience、`exp`、`nbf` 分别防什么。
2. 401 是身份无效，403 是身份有效但无权。
3. Role 和 Permission 只能来自已验证 Claims，不能相信请求体或自报 Header。
4. Controller 和业务服务必须保留权限检查，单安全域不等于无授权。
5. `ProductionConfigurationGuard` 的 fail-close：配置不安全就拒绝生产启动。

练习：画出 `Bearer Token -> JwtDecoder -> ActorResolver -> Controller`；设计无审批权限操作者尝试批准高风险动作的测试。

### 第二课：审批、Action Hash 与 Lease

重点源码：

```text
src/main/java/com/cup/opsagent/approval/ActionHasher.java
src/main/java/com/cup/opsagent/approval/ApprovalService.java
src/main/java/com/cup/opsagent/approval/JdbcApprovalRepository.java
src/main/java/com/cup/opsagent/approval/ExecutionLease.java
src/main/resources/db/migration/V2__approval_state_machine_constraints.sql
```

你要学会：

1. Canonical Arguments 让同一动作具有稳定表达。
2. Action Hash 绑定工具、参数和风险，防止“批准 A，执行 B”。
3. Approval 和 Lease 都有 TTL，Lease 只能消费一次。
4. approve/reject/consume 必须由数据库条件更新和约束保证原子性。
5. `synchronized` 只能保护单进程，不能保护多实例。

练习：推演两个审批人同时 approve，以及 approve/reject 同时发生时的结果。

### 第三课：持久化 Execution 与恰好一次幻觉

重点源码：

```text
src/main/java/com/cup/opsagent/execution/ExecutionRecord.java
src/main/java/com/cup/opsagent/execution/ExecutionCoordinator.java
src/main/java/com/cup/opsagent/execution/ExecutionWorker.java
src/main/java/com/cup/opsagent/execution/JdbcExecutionRepository.java
src/main/resources/db/migration/V3__persistent_execution_jobs.sql
```

状态机：

```text
PENDING -> CLAIMED -> RUNNING
                    -> SUCCEEDED
                    -> VERIFICATION_FAILED
                    -> FAILED
                    -> RECOVERY_REQUIRED
PENDING -> CANCELLED
```

你要学会：

1. API 只提交任务，Worker 才执行副作用。
2. claim、workerId、lockExpiresAt、heartbeat 如何构成任务租约。
3. 幂等键把重试绑定到原任务，不是简单丢弃重复请求。
4. `SAFE_RETRY`、`IDEMPOTENT`、`NON_IDEMPOTENT` 恢复策略不同。
5. 命令成功但结果写库前崩溃，是本地数据库无法消除的 crash window。
6. 不可幂等结果不确定时进入 `RECOVERY_REQUIRED`，不能盲目自动重试。

练习：画出“宿主副作用成功、数据库写结果失败”的时间线，并解释为什么不能宣称严格恰好一次。

### 第四课：Schema 驱动 Tool 插件

重点源码：

```text
src/main/java/com/cup/opsagent/tool/core/ToolDefinition.java
src/main/java/com/cup/opsagent/tool/core/ToolRegistry.java
src/main/java/com/cup/opsagent/tool/core/ToolSchemas.java
```

Tool 元数据包括：

```text
name/version/title/description
inputSchema/outputSchema
riskLevel/requiredPermissions
readOnly/destructive/requiresApproval
idempotencyClass/supportedOperatingSystems
timeoutMs/outputLimitBytes
verifier/rollbackCapability
mcpExposed/enabled/outputSensitivity
```

你要学会：

1. `additionalProperties=false` 如何缩小攻击面。
2. 风险、权限和审批要求只能由服务端定义。
3. `mcpExposed=false` 默认关闭，再加显式 Allowlist。
4. Registry 启动时拒绝重名、非法 Schema、缺失 Verifier。
5. 同一 Schema 服务于 LLM 规划、MCP 发现、参数校验和合同测试。

练习：先写 Schema，再实现一个只读 `inspect_clock` Tool；验证额外参数会被拒绝。

### 第五课：确定性意图安全校验

重点源码：

```text
src/main/java/com/cup/opsagent/safety/SafetyOrchestrator.java
src/main/java/com/cup/opsagent/safety/validation/ToolSchemaValidator.java
src/main/java/com/cup/opsagent/safety/intent/IntentSafetyValidator.java
```

校验顺序：

```text
Tool lookup -> Schema -> Intent Safety -> Policy -> Approval/Block/Allow
```

当前规则覆盖递归删除、危险 chmod/chown、认证材料修改、磁盘破坏、关机重启、SIGKILL、核心服务禁用、防火墙清空、网卡关闭、提权、Docker/Kubernetes 破坏、`sh -c`、`eval`、`python -c`、`curl | sh`、控制字符、Unicode Bidi、路径穿越、符号链接和超长参数。

你要学会：

1. Schema 正确只代表格式正确，不代表行为安全。
2. 决策应输出 rule ID、reason、effectiveRisk 和 policyVersion。
3. 风险只能升高，不能接受客户端下调。
4. 模型分类只能辅助，确定性规则才是安全边界。
5. `ALLOW / REQUIRE_APPROVAL / DENY` 比 boolean 更适合运维。

练习：为 `rm -rf /`、`chmod -R 777 /etc`、`curl | sh`、`python -c`、`../../etc/passwd` 写预期规则和决策。

### 第六课：OS 感知与最小权限执行

重点源码：

```text
src/main/java/com/cup/opsagent/os/OperatingSystemCapabilityDetector.java
src/main/java/com/cup/opsagent/executor/restricted/RestrictedOperationCatalog.java
src/main/java/com/cup/opsagent/executor/restricted/LocalRestrictedExecutor.java
src/main/java/com/cup/opsagent/tool/os/
```

你要学会：

1. 检测 OS、发行版、systemd、`/proc`、命令绝对路径和当前账户。
2. 固定 Operation ID 和结构化参数映射为固定 argv，不让模型生成 shell。
3. `ProcessBuilder(List<String>)` 不经过 shell 解释；环境变量也要清空。
4. `ss -> netstat`、`systemctl -> service` 只能做固定安全降级。
5. PID、端口、服务名、网卡名必须严格限制。
6. 超时、输出上限、并发 Semaphore、子进程树终止都属于安全控制。
7. 证据应包含 `collectedAt`、`hostId`、`truncated`、`redacted`、`evidenceHash`。
8. 本地 Executor 拒绝特权动作，特权动作应进入独立远端边界。

练习：从 `inspect_network` 跟到最终 argv；删除 `ss` capability，说明为何只能退到固定 `netstat`。

### 第七课：MCP 协议适配

重点源码：

```text
src/main/java/com/cup/opsagent/mcp/McpHttpServerConfiguration.java
src/main/java/com/cup/opsagent/mcp/McpStdioServerConfiguration.java
src/main/java/com/cup/opsagent/mcp/McpServerProtocolFactory.java
src/main/java/com/cup/opsagent/mcp/McpProtocolAdapter.java
src/main/java/com/cup/opsagent/mcp/McpSessionRegistry.java
src/main/java/com/cup/opsagent/mcp/McpToolApplicationService.java
src/main/java/com/cup/opsagent/mcp/McpResourceApplicationService.java
src/main/resources/db/migration/V8__durable_mcp_invocations.sql
```

项目使用 MCP Java SDK 2.0.0，提供 Streamable HTTP 和本地 stdio，实现 `initialize`、`initialized`、`ping`、`tools/list`、`tools/call`、`resources/list`、`resources/read` 和取消通知。

你要学会：

1. Host、Client、Server、Transport、Session、Tool、Resource 的角色。
2. `tools/list` 也要按 Scope、Permission 和 Allowlist 过滤。
3. Session 要绑定 Actor/Scopes，并限制超时和并发。
4. 有副作用的 `tools/call` 禁止直接调用 `OpsTool.execute()`。
5. `APPROVAL_REQUIRED` 和 `QUEUED` 返回 Resource URI，不无限挂起请求。
6. MCP 幂等身份绑定 actor、session/request、toolVersion 和 actionHash。
7. V8 持久化 invocation，使重放返回原审批或原执行。

只读路径：

```text
MCP -> Identity/Scope/Permission -> Schema/Intent/Policy
    -> Restricted read-only Tool -> Verifier -> Evidence/Audit
```

状态变更路径：

```text
MCP -> Identity/Scope/Permission -> Schema/Intent/Policy
    -> Approval -> Lease -> Persistent Execution -> Worker -> Verifier/Audit
```

### 第八课：签名审计与 Outbox

重点源码：

```text
src/main/java/com/cup/opsagent/audit/AuditHasher.java
src/main/java/com/cup/opsagent/audit/AuditLogService.java
src/main/java/com/cup/opsagent/audit/JdbcAuditTraceRepository.java
src/main/java/com/cup/opsagent/audit/AuditIntegrityService.java
src/main/java/com/cup/opsagent/audit/MountedFileAuditKeyProvider.java
src/main/java/com/cup/opsagent/audit/AuditAnchorWorker.java
src/main/resources/db/migration/V5__signed_append_only_audit_events.sql
src/main/resources/db/migration/V6__serialize_audit_appends.sql
src/main/resources/db/migration/V7__audit_anchor_outbox.sql
```

你要学会：

1. `previousHash + canonical event -> HMAC-SHA256` 形成链。
2. HMAC 比普通 SHA-256 多了秘密密钥，攻击者不能仅靠重算伪造。
3. sequence、keyId、schemaVersion 的用途。
4. 并发 append 必须数据库串行化，避免争用同一链头。
5. 历史 key 用于验证，current key 用于新签名。
6. Transactional Outbox 解决数据库与外部发布的双写可靠性。
7. claim TTL、指数退避、稳定 anchorId 支持崩溃恢复和幂等发布。
8. 没有真实外部不可变 Publisher，就不能宣称抵抗 DBA 篡改。

### 第九课：生产工程

继续阅读：

```text
src/main/java/com/cup/opsagent/ratelimit/
src/main/java/com/cup/opsagent/observability/
web/src/auth/AuthProvider.ts
Dockerfile
docker-compose.production.example.yml
docs/operations.md
docs/database-migrations.md
docs/production-readiness.md
```

重点掌握单机与分布式限流、高基数指标风险、Health/Metrics/Alert/SLO 的区别、Flyway 只追加迁移、非 root 容器、OIDC Authorization Code + PKCE。

## 3. 十二条核心设计原则

```text
1. 不信任客户端身份、角色、权限、风险和 approved 字段。
2. Schema 正确不等于意图安全。
3. Policy 通过不等于执行安全，Executor 仍要独立限权。
4. Approval 必须绑定 Action Hash。
5. API 提交和宿主副作用执行必须解耦。
6. 幂等不等于严格恰好一次。
7. 不可幂等结果不确定时宁可人工恢复。
8. MCP 是适配器，不是第二套安全体系。
9. 审计不是日志，而是可校验证据。
10. 没有外部见证就不能宣称绝对不可篡改。
11. 生产配置不安全时应拒绝启动。
12. 安全声明必须受测试证据边界约束。
```

下一步阅读 `01-source-walkthrough-and-boundaries.md`，按照真实调用链学习，并核对哪些成果已经验收、哪些仍需补测。
