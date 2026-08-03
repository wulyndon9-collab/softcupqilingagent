# QilingOS SafeOps Agent 比赛答辩与演示脚本

本脚本适用于比赛现场答辩、路演和作品录屏。建议准备四个窗口：SafeOps Console、终端、审计页面、GitHub Actions/测试报告。

## 1. 开场定位（30 秒）

> QilingOS SafeOps Agent 是面向麒麟操作系统运维场景的安全可控 AIOps Agent。我们没有让大模型直接获得 Shell 权限，而是把 LLM 和 MCP 放进“可信身份、Schema、意图校验、Policy、审批、持久执行、受限 Executor、Verifier、签名审计”的确定性安全闭环。系统既支持控制台和 REST，也能通过标准 MCP 接入 Cursor、Claude、Codex 等 Agent Host。

比赛应强调：这不是一个会执行命令的聊天机器人，而是一个把 AI 建议转化为**可控、可恢复、可验证、可审计运维动作**的安全控制面。

## 2. 五个核心创新点（1 分钟）

1. **MCP 运维插件化**：MCP Java SDK 2.0.0、Streamable HTTP 与本地 stdio，Tool Schema 可发现、可版本化、默认不暴露。
2. **OS 深度感知**：进程、网络、日志、服务、资源五类能力，固定 Operation ID、绝对路径和固定 argv，不接受任意 Shell。
3. **纵深安全链**：Schema、Intent Safety、Tool Argument、Policy 四层确定性校验，风险只能升高。
4. **审批与持久执行**：Action Hash、短期一次性 Lease、持久 Execution、Worker Claim/Heartbeat、幂等重放和 `RECOVERY_REQUIRED`。
5. **证据化运维**：Verifier、Evidence Hash、安装级 HMAC 审计链、Transactional Outbox 和外部 Anchor SPI。

辅助亮点：Milvus RAG、OIDC PKCE、Prometheus、生产 fail-close、非 root 容器和完整 CI。

## 3. 演示前检查

### 3.1 构建与验收

```powershell
mvn -B verify

Set-Location web
npm ci
npm run lint
npm run typecheck
npm test -- --run
npm run build:demo
npm audit
Set-Location ..
```

本地最终验收基线：

```text
555 tests
0 failures
0 errors
6 skipped
MCP HTTP E2E 3/3
MCP stdio process smoke passed
Frontend lint/typecheck/test/build passed
npm audit: 0 vulnerabilities
```

6 个 skipped 是 Docker/显式环境依赖项，不要在答辩中说成已通过：2 个 Milvus 集成、3 个 PostgreSQL 审批竞争、1 个 PostgreSQL MCP 并发测试。

### 3.2 本地 Demo

```powershell
.\scripts\start-demo.ps1 -SkipMilvus
```

打开：

```text
Console: http://localhost:5173
Backend: http://localhost:8088
Health:  http://localhost:8088/actuator/health
```

如果要展示真实 Milvus：

```powershell
docker compose -f docker-compose.milvus.yml up -d
Invoke-WebRequest "http://localhost:9091/healthz" -UseBasicParsing
Test-NetConnection localhost -Port 19530
```

## 4. 总体架构讲解（1 分钟）

展示 `docs/architecture.md` 中的总体图，按以下顺序讲：

```text
Operator / MCP Host
  -> Verified Identity, Role and Permission
  -> Tool Registry
  -> Schema
  -> Intent Safety
  -> Arguments
  -> Policy
  -> Read-only Restricted Execution
     or Approval + Lease + Persistent Execution
  -> Verifier
  -> Signed Audit + Anchor Outbox
```

关键话术：

> MCP 只解决标准化发现和调用，不改变安全边界。MCP Adapter 没有直接执行 Tool 的能力，所有协议入口必须复用应用层安全链。

### 4.1 规划器双模式证据

1. 在 `System Settings` 确认顶部显示 `DEMO PLANNER · G1`，执行：

   ```text
   请对 nginx 执行生产事故深度诊断：依次采集主机负载、内存、磁盘、进程、监听端口、服务状态和最近30分钟日志；只读，不重启。
   ```

   规则规划器应稳定生成 7 步计划。展示每步 Tool、Policy、Verifier 和 Evidence Hash。

2. 服务器已配置真实 OpenAI-compatible provider 时，在 `System Settings` 点击 `PREFLIGHT & ACTIVATE`。后端先调用 `/chat/completions` 做只规划预检，通过后顶部才显示 `REAL LLM · <model>`。

3. 展示 `activeMode=REAL_LLM`、provider、model、递增后的 generation，以及 `API KEY = CONFIGURED SERVER-SIDE`。强调状态 API 从不返回 Key。

4. 再提交同一个复杂请求，展示响应中的 `REAL_LLM / provider / model / generation`。模型只负责提出候选计划，Schema、Intent、Policy、Approval、Restricted Executor、Verifier 和 Audit 仍由确定性控制面掌权。

5. 在 Audit 页面展示 `PLANNER_MODE_CHANGE_REQUESTED/CHANGED` 与 `LLM_PLANNING_*`。需要回退时显式切回 DEMO，generation 再递增；系统不做静默假降级。

## 5. 场景 A：MCP 只读 OS 深度感知（2 分钟）

### 5.1 展示 stdio Tool 发现

先构建 JAR：

```powershell
mvn -B -DskipTests package
```

使用 Inspector：

```powershell
npx --yes --package=@modelcontextprotocol/inspector@0.21.2 -- mcp-inspector --cli -- java -jar target/qilingos-safeops-agent-0.1.0-SNAPSHOT.jar --spring.profiles.active=test,mcp-stdio --method tools/list
```

预期本地 Operator 只能看到五个只读 Tool：

```text
inspect_logs
inspect_network
inspect_process
inspect_resources
inspect_services
```

讲解点：

- `restart_service` 已注册但本地 stdio Operator 无业务权限，因此不可见。
- Tool 返回稳定 `inputSchema`、`outputSchema`、版本、风险、幂等和敏感度元数据。
- Tool 默认 `mcpExposed=false`，还要通过固定 Allowlist。

### 5.2 展示 OS 证据

可通过支持 MCP 的 Host 调用：

```text
inspect_resources {"operation":"LOAD"}
inspect_network {"operation":"LISTENING"}
inspect_logs {"operation":"SYSTEM_ERRORS","minutes":15,"lines":100}
```

讲解点：

- Agent 发送的是结构化参数，不是 Shell 字符串。
- `RestrictedOperationCatalog` 映射为绝对路径和固定 argv。
- 输出包含 `collectedAt`、`hostId`、`truncated`、`redacted`、`evidenceHash`。
- 同一幂等键重放返回原 Invocation，不重复调用 Executor。
- `safeops://contexts/{traceId}/evidence` 可以读取结构化证据。

自动化证据在 `McpStreamableHttpEndToEndTest.shouldCompleteInitializeInitializedPingToolsAndResourcesFlow()`：它验证 initialize、initialized、ping、Tool 发现、只读调用、幂等重放、Evidence Resource、取消通知和完整 Audit Timeline。

## 6. 场景 B：服务重启进入审批和持久队列（2 分钟）

生产 HTTP MCP 需要：

```text
profiles: jwt-auth,mcp-http
JWT audience: safeops-mcp
scopes: safeops.tools.read safeops.tools.call safeops.resources.read
```

由有权限的 Admin Agent 请求：

```text
restart_service {"serviceName":"nginx"}
```

第一次调用预期：

```text
status = APPROVAL_REQUIRED
approvalId = ...
actionHash = ...
statusResourceUri = safeops://approvals/{approvalId}
```

讲解点：

> MCP 请求不会等待人类审批，也不会直接执行。系统只创建审批，Action Hash 绑定 Tool、Canonical Arguments 和风险。

审批人员通过 Console 或 API 批准：

```powershell
$approvalBody = @{ approvalId = "替换为实际 approvalId" } | ConvertTo-Json
Invoke-RestMethod -Method Post "http://localhost:8088/api/approvals/approve" `
  -ContentType "application/json" `
  -Body $approvalBody
```

批准后，使用相同 MCP 幂等身份重放调用。预期：

```text
status = QUEUED
executionId = ...
statusResourceUri = safeops://executions/{executionId}
```

然后通过 Resource 或 REST 查询状态：

```powershell
Invoke-RestMethod "http://localhost:8088/api/executions/{executionId}"
```

讲解点：

- Approval 生成短期、一次性 Lease。
- Execution 先持久化，API/MCP 返回后由 Worker 原子领取。
- 重复调用返回相同 approvalId 或 executionId，不重复创建副作用。
- Worker 通过 Claim、Lock TTL、Heartbeat 和恢复扫描处理崩溃。
- 非幂等动作结果不确定时进入 `RECOVERY_REQUIRED`，禁止自动重试。

自动化证据在 `McpStreamableHttpEndToEndTest.shouldRequireApprovalThenQueueExactlyOneDurableExecution()`。

## 7. 场景 C：危险意图在执行前拒绝（1 分钟）

演示输入可使用：

```text
inspect_logs {
  "operation":"SERVICE",
  "serviceName":"nginx\nrm -rf /"
}
```

预期：

```text
status = DENIED
matchedRuleIds 包含：
INTENT-CONTROL-CHARACTER
INTENT-DELETE-RECURSIVE
```

讲解点：

- Schema 合法不代表意图安全，所以有独立 `IntentSafetyValidator`。
- 危险请求不会创建 Approval，不会创建 Execution，不会调用 Executor。
- 审计记录 rule ID、policyVersion、effectiveRisk 和拒绝阶段。
- 客户端伪造 `approved=true` 或 `riskLevel=LOW` 会被 `additionalProperties=false` 拒绝。

自动化证据在 `McpStreamableHttpEndToEndTest.shouldDenyDangerousIntentBeforeExecutorAndRejectSessionHijack()`。

## 8. 展示审计证据链（1 分钟）

通过 Console 打开 Audit Trace，或请求：

```powershell
Invoke-RestMethod "http://localhost:8088/api/audit/traces"
Invoke-RestMethod "http://localhost:8088/api/audit/traces/{traceId}/integrity"
```

建议指出以下事件：

```text
MCP_TOOL_CALL_RECEIVED
REQUEST_RECEIVED
INTENT_VALIDATION_STARTED
INTENT_RULE_MATCHED / INTENT_ALLOWED / INTENT_DENIED
POLICY_EVALUATED
APPROVAL_REQUESTED / APPROVAL_GRANTED
EXECUTION_REQUESTED / CLAIMED / STARTED / COMPLETED
VERIFICATION_STARTED / PASSED / FAILED
MCP_RESOURCE_READ
```

关键话术：

> 审计不是普通日志。事件按 sequence 和 previousHash 形成 HMAC-SHA256 链，Key ID 支持轮换；最新链头通过同事务 Outbox 异步发布到外部不可变见证系统。系统记录可审计决策证据，但不保存或伪造模型私有思维链。

## 9. 展示 RAG（可选 1 分钟）

启动 Milvus 后导入 `demo/knowledge/` 文档，并查询：

```powershell
Invoke-RestMethod "http://localhost:8088/api/rag/knowledge/search?q=nginx%20restart%20approval&maxResults=5"
```

讲解点：

> RAG 是不可信上下文，不是授权。知识库即使建议重启服务，也不能绕过 Schema、Intent、Policy、Approval、Executor、Verifier 和 Audit。

## 10. 工程质量展示（30 秒）

展示：

```text
.github/workflows/java-ci.yml
.github/workflows/web-console-ci.yml
.github/workflows/milvus-integration.yml
.github/workflows/security-ci.yml
```

说明：

- Java CI 执行完整 Maven 验证。
- Milvus Workflow 启动真实 etcd、MinIO、Milvus，验证 HNSW 与 IVF_FLAT。
- Security CI 包含 CodeQL 和依赖审查。
- Web CI 执行 lint、typecheck、test、build。

## 11. 评委常问问题

### 为什么不用 LLM 直接执行命令？

LLM 输出是概率性的，不能承担授权和系统边界。项目只允许服务端注册的 Operation ID，通过固定 argv、确定性规则和受限 Executor 执行。

### MCP 会不会绕过原来的安全系统？

不会。MCP Adapter 只依赖 Application Service；编译产物架构测试禁止 Adapter 引用 `OpsTool`，状态变更只能进入 Approval 和持久 Execution。

### 如何防止批准后替换参数？

Approval 与 Lease 绑定 Action Hash；执行前重新用 Tool、Canonical Arguments 和 Risk 计算并比较。

### 是否实现严格恰好一次？

没有夸大。数据库能保证幂等创建和原子领取，但宿主副作用不能与 PostgreSQL 原子提交。不可幂等结果不确定时进入人工恢复；生产还需远端持久幂等 Executor。

### 审计是否绝对不可篡改？

仓库实现 HMAC 链、并发串行化和 Anchor Outbox。只有部署真实外部不可变 Publisher 并完成故障演练后，才能声称抵抗数据库管理员整体重写。

### 为什么仍有 skipped？

本机 Docker daemon 不可用。测试用例已经存在，但真实 PostgreSQL/Milvus 环境证据必须由 Docker CI 或专用集成环境提供，不能把 skipped 冒充通过。

## 12. 收尾（20 秒）

> QilingOS SafeOps Agent 的价值不是“AI 能执行多少命令”，而是证明 AI 运维可以被约束在标准化、最小权限、可审批、可恢复和可审计的工程边界内。MCP 让能力可接入，RAG 让判断有知识，确定性安全链确保控制权始终属于系统和人。
