# 第十八章源码走读、验收边界与答辩练习

## 1. 不按目录读，按请求流读

### 第一遍：审批与执行主链

```text
ApprovalController
  -> ApprovalService
  -> JdbcApprovalRepository
  -> ExecutionController
  -> ExecutionCoordinator.submit
  -> JdbcExecutionRepository
  -> ExecutionWorker
  -> ApprovedActionExecutor
  -> VerificationOrchestrator
```

观察点：

1. `ApprovalService.requestApproval()` 计算并保存 Action Hash。
2. `approveAtomically()` 只允许未过期 `PENDING` 进入 `APPROVED`。
3. Approval 产生短期、一次性的 Execution Lease。
4. `ExecutionCoordinator.submit()` 再算一次 Action Hash，与 Lease 比较。
5. `createOrGet()` 通过安装级幂等键返回原任务。
6. Worker 用 claim 和 lock TTL 获取执行权。
7. 执行后必须经过 Verifier；执行成功不代表验证成功。
8. Lease 已消费、非幂等动作又发生异常时，进入 `RECOVERY_REQUIRED`。

你应能解释：

```text
Approval 证明“人同意这个动作”；
Lease 证明“这次批准尚可被一次性使用”；
Execution 记录“任务当前执行到哪一步”。
```

三个对象职责不同，不能简单合并。

### 第二遍：MCP 只读调用链

```text
McpHttpServerConfiguration
  -> McpServerProtocolFactory
  -> McpProtocolAdapter.callTool
  -> McpToolApplicationService.call
  -> SafetyOrchestrator.checkDetailed
  -> OS Inspection Tool
  -> LocalRestrictedExecutor
  -> VerificationOrchestrator
  -> McpInvocationRepository.finish
  -> AuditLogService
```

观察点：

1. HTTP Transport 先建立可信 Transport Context。
2. Adapter 负责协议 DTO 转换、响应大小和超时，不承担核心授权决策。
3. Application Service 校验 MCP Scope 和业务 Permission。
4. Tool 必须 `mcpExposed=true` 且出现在服务端 Allowlist。
5. Schema、Intent、Policy 都通过后，只有 read-only Tool 可以同步执行。
6. 执行器使用固定 Operation ID、固定 argv、绝对命令路径。
7. 结果包含结构化证据、Verifier 结果和 Evidence Hash。
8. Invocation 与 Audit 都持久记录结果。

### 第三遍：MCP 状态变更调用链

```text
McpToolApplicationService.call
  -> SafetyOrchestrator
  -> createApprovalInvocation
  -> ApprovalService.requestApproval
  -> 返回 APPROVAL_REQUIRED + safeops://approvals/{id}
  -> 人工批准
  -> 相同幂等调用进入 resumeApprovalInvocation
  -> ExecutionCoordinator.submit
  -> 返回 QUEUED + safeops://executions/{id}
  -> ExecutionWorker 异步执行
```

关键不变量：

```text
非 read-only MCP Tool 没有直接执行分支。
```

如果 Policy 错误地允许了状态变更工具，应用服务仍会因没有进入 Approval Path 而失败。这是纵深防御。

### 第四遍：审计链

```text
AuditLogService.append
  -> AuditTraceRepository.append
  -> 读取并锁定当前链头
  -> 分配 sequence
  -> AuditHasher HMAC 签名
  -> 插入 append-only event
  -> 同事务写入/更新 anchor outbox
  -> AuditAnchorWorker claim
  -> AuditAnchorPublisher.publish
```

要区分三个问题：

1. Hash chain：发现历史事件被改动或删除。
2. 数据库串行化：避免并发事件争用同一 previousHash。
3. 外部 anchor：防止拥有数据库权限的人修改事件后整体重算。

## 2. 数据库迁移学习地图

```text
V1：初始 Approval / Lease / Audit
V2：审批状态机约束和原子决策
V3：持久 Execution、幂等、锁、恢复字段
V4：历史分区列；V9：保留数据并移除分区架构
V5：签名审计事件、sequence、keyId
V6：审计 append 串行化
V7：审计链头 Durable Outbox
V8：持久 MCP Invocation
```

学习迁移时每个版本回答四个问题：

1. 新增了什么不变量？
2. 由 Java 保证还是数据库保证？
3. 旧数据如何回填？
4. 新旧应用版本能否混跑？

## 3. 测试与事实边界

### 最终完整验收

2026-07-15 在生产化与 MCP 专项全部落地后重新执行：

```text
mvn -B verify：成功
528 tests，0 failures，0 errors，6 skipped
MCP Streamable HTTP A/B/C：3/3 通过
MCP stdio 真实子进程 Smoke：通过
Intent Safety：17/17 通过
前端 lint / typecheck / test / build：成功
npm audit：0 vulnerabilities
```

6 个 skipped 是：

```text
2 个需显式 Milvus 环境的集成测试
3 个需 Docker 的 PostgreSQL Approval/Lease 并发测试
1 个需 Docker 的 PostgreSQL MCP Invocation 并发测试
```

本机 Docker daemon 不可用。H2/JDBC、Flyway V1-V8、MCP HTTP/stdio、内存并发和迁移测试通过，但不能替代真实 PostgreSQL/Milvus。

### MCP 专项验收证据

仓库已经实现并测试：

```text
MCP Java SDK 2.0.0
Streamable HTTP 与 stdio
Protocol Adapter、Identity、Session、Tool、Resource
V8 durable invocation
五类 OS Inspection Tool
IntentSafetyValidator
Local/Remote validating Restricted Executor
MCP 执行边界架构测试
```

`McpStreamableHttpEndToEndTest` 直接覆盖三条比赛链路：只读证据和幂等重放、危险请求执行前拒绝、服务重启审批后只创建一个持久 Execution。`McpStdioProcessSmokeTest` 使用真实 Java 子进程验证 stdout 仅含协议帧。

准确说法是：

```text
功能和自动化验收已完成；
真实 PostgreSQL/Milvus 的 6 个环境依赖项仍需在 Docker CI 跑到 0 skipped；
生产还需要部署方提供 Remote Executor、分布式限流、KMS/Vault 和不可变 Anchor 适配器。
```

不要把“自动化测试通过”扩大为“全部外部生产基础设施已经交付”。

## 4. 当前残余风险

### P0：Remote Executor

本地宿主副作用不能和 PostgreSQL 结果写入原子提交，也缺少可靠的 executionId 远端取消。应实现：

```text
mTLS
远端持久幂等
短期 capability token
签名执行证据
按 executionId 查询和取消
请求 expiry / host / toolVersion / actionHash 复验
```

### P1：外部系统与真实集成

```text
真实 PostgreSQL/Milvus 测试跑到 0 skipped
KMS/Vault AuditKeyProvider
不可变 AuditAnchorPublisher
Redis/Bucket4j 等分布式 RateLimiter
MCP 协议、Transport、Session、Resource、幂等和安全绕过测试
```

### P2：生产运行证据

```text
OpenTelemetry 与正式 Dashboard
负载、Soak、Chaos、DR 演练
前端 Playwright E2E
Kubernetes/Helm、SBOM、镜像签名、容器扫描
```

## 5. 七天学习计划

### 第 1 天：身份与授权

阅读 JWT、Actor、Role、Permission、Production Guard。输出一张可信身份数据流图。

### 第 2 天：审批与并发

阅读 Approval、Action Hash、Lease、V2。手推 approve/approve 与 approve/reject 竞争。

### 第 3 天：执行状态机

阅读 ExecutionCoordinator、Worker、Repository、V3。画崩溃窗口和恢复路径。

### 第 4 天：Tool 与 Intent Safety

阅读 ToolDefinition、Registry、Schema Validator、IntentSafetyValidator。为六个危险输入设计测试。

### 第 5 天：OS 与 Restricted Executor

从五类 Inspection Tool 跟到固定 argv。解释输入限制、超时、输出截断、环境清理和 Evidence Hash。

### 第 6 天：MCP

跟踪 `initialize`、`tools/list`、只读 `tools/call` 和状态变更 `tools/call`，各画一张调用图。

### 第 7 天：审计与生产证据

阅读 HMAC Chain、V6 串行追加、V7 Outbox、Metrics 和 Readiness。区分“实现了”“测试过”“生产环境证明过”。

## 6. 答辩题

### 基础题

1. 项目中的 MCP 用来做什么？
2. 为什么不能让 LLM 直接执行 shell？
3. JWT issuer 与 audience 分别验证什么？
4. 为什么单安全域仍必须保留 Role 和 Permission 检查？
5. Tool Schema 为什么禁止额外字段？
6. 前端隐藏按钮为什么不等于授权？

### 进阶题

7. Approval、Lease、Execution 为什么是三个对象？
8. Action Hash 如何防止批准内容被替换？
9. Worker 为什么需要 claim、heartbeat、lock expiry？
10. 幂等与恰好一次有什么不同？
11. 为什么不可幂等结果不确定时不能自动重试？
12. IntentSafetyValidator 与 PolicyEngine 有何区别？
13. 为什么 `tools/list` 也必须权限过滤？
14. 为什么只读 MCP Tool 可以短时同步，服务重启必须排队？
15. 为什么 JSON-RPC request ID 不能单独作为幂等键？
16. 如何证明 MCP Adapter 没有绕过原安全链？

### 高级题

17. HMAC Hash Chain 比普通 SHA-256 Chain 强在哪里？
18. DBA 能改事件并重算整条链时，外部 Anchor 如何帮助？
19. Transactional Outbox 解决了什么，又没有解决什么？
20. 为什么本地数据库幂等不能证明宿主副作用严格恰好一次？
21. Remote capability token 应绑定哪些字段？
22. Prometheus 为什么不能使用 actorId、traceId、executionId 标签？
23. 为什么生产缺少外部 limiter 或 anchor publisher 时应启动失败？
24. `evidenceHash` 能证明什么，不能证明什么？

## 7. 实践任务

### 任务 A：只读 MCP 链路

为 `inspect_process` 设计测试，证明：

```text
无 read scope 看不到工具
无业务 Permission 看不到工具
非法参数在 Schema 阶段拒绝
执行使用固定 argv
输出受字节限制
结果经过 Verifier
审计包含 MCP、Intent、Policy、Context Tool 事件
```

### 任务 B：状态变更 MCP 链路

为 `restart_service` 设计测试，证明：

```text
首次调用返回 APPROVAL_REQUIRED
批准前不会创建 Execution
批准后重放创建一个 Execution 并返回 QUEUED
重复调用返回同一个 approvalId/executionId
MCP Application Service 不直接调用 Tool.execute
```

### 任务 C：危险输入

证明 `rm -rf /` 被 IntentSafetyValidator 拒绝，并且：

```text
不创建 Approval
不创建 Execution
不调用 RestrictedExecutor
审计保存 matchedRuleIds 和 policyVersion
```

### 任务 D：授权边界

让普通 Operator 尝试批准动作、取消执行和人工恢复，验证不同业务权限会稳定拒绝越权操作。

## 8. 入门合格自述

不看文档讲清下面内容，就说明本章入门合格：

```text
外部 MCP Host 只能发现服务端明确暴露且当前身份有权看到的 Tool。
调用先经过可信身份、Role、Scope、Permission、Schema、意图安全和 Policy。
只读 OS 感知使用固定 Operation ID、绝对路径和固定 argv，在受限执行器中限制超时、输出和并发，结果经过验证并形成证据哈希。
状态变更不能由 MCP 直接执行，而是创建审批；审批通过后签发绑定 Action Hash 的一次性 Lease，再创建持久 Execution，由 Worker 原子领取执行。
不可幂等任务结果不确定时进入人工恢复，不能宣称严格恰好一次。
所有关键阶段写入安装级 HMAC 审计链，并通过 Durable Outbox 尝试把链头发布到外部不可变系统。
```
