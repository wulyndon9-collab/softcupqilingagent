# QilingOS SafeOps Agent 比赛项目说明书

## 一、项目名称

**QilingOS SafeOps Agent——面向麒麟操作系统的安全可控智能运维 Agent**

## 二、项目摘要

随着大模型进入运维场景，传统“自然语言转 Shell”方案暴露出命令注入、权限失控、误操作、重复执行和审计不可验证等风险。QilingOS SafeOps Agent 面向国产操作系统运维场景，构建了一套以确定性安全控制为核心的智能运维平台。

系统采用 Java 21、Spring Boot、React、PostgreSQL、Milvus 和 MCP Java SDK，支持规则/大模型规划、RAG 运维知识检索、MCP Tool 插件、五类 OS 深度感知、危险意图校验、人工审批、持久化执行、最小权限 Executor、结果验证和 HMAC 签名审计。

本项目的核心理念是：

> 大模型负责提出计划，安全系统负责决定计划是否能执行；MCP 负责标准化接入，不负责授予操作系统权限。

## 三、行业痛点

### 1. LLM 生成命令不可直接信任

模型输出具有概率性，可能产生危险参数、间接 Shell、路径穿越和提示注入后的高危操作。仅靠 Prompt 声明“请安全执行”不能构成安全边界。

### 2. 传统 Agent 缺少授权闭环

很多 Demo 只判断“命令是否危险”，却没有把具体 Tool、参数和风险绑定到审批结果，存在批准内容被替换或重复消费的问题。

### 3. API 线程直接执行导致不可恢复

命令成功后、结果写库前发生崩溃，系统无法确认宿主状态。如果自动重试不可幂等动作，可能造成二次破坏。

### 4. OS 工具接入容易退化为任意 Shell

`lsof`、`journalctl`、`systemctl` 等能力如果由模型自由拼接，可能绕过参数边界、读取敏感数据或获得提权路径。

### 5. MCP 标准接入可能形成新的旁路

如果 MCP Server 直接调用 Tool，原有 JWT、Policy、Approval、RBAC 和 Audit 都可能被绕过。

### 6. 普通日志无法满足事故追责

日志可以被修改，缺少事件序列、前序哈希、密钥轮换和外部见证，难以证明安全决策和执行事实。

## 四、解决方案

### 1. Schema 驱动 MCP Tool

每个 Tool 声明版本、输入/输出 Schema、风险、权限、幂等性、OS、超时、输出上限、Verifier、回滚能力和 MCP 暴露策略。默认不暴露，必须进入固定服务端 Allowlist。

### 2. 四层确定性安全校验

```text
JSON Schema
  -> IntentSafetyValidator
  -> Tool Argument Validator
  -> Policy Engine
```

规则覆盖危险删除、宽权限修改、磁盘破坏、提权、网络破坏、容器破坏、间接 Shell、管道下载执行、控制字符、Unicode Bidi、路径穿越、符号链接和超长参数。风险只能升高。

### 3. Approval、Action Hash 与一次性 Lease

高风险动作不会直接执行。Approval 绑定 Tool、Canonical Arguments 和 Risk 的 Action Hash；批准后生成短期、一次性 Lease；执行前再次计算 Action Hash，防止批准后篡改参数。

### 4. 持久 Execution 与保守恢复

执行请求持久化为状态机，由 Worker 原子 Claim、Heartbeat 和恢复扫描。幂等重放返回原任务；不可幂等任务结果不确定时进入 `RECOVERY_REQUIRED`，由人工确认，不盲目自动重试。

### 5. 固定 Operation ID 的 OS 感知

五类 OS Tool 不接受任意命令，只能提交固定 Operation ID 和结构化参数。Catalog 将其映射为绝对命令路径和固定 argv，配合受控环境、超时、输出上限、并发限制、子进程树终止和秘密脱敏。

### 6. MCP 安全复用

MCP 支持 Streamable HTTP 和本地 stdio，实现 Tool/Resource 标准协议。MCP Adapter 不引用 `OpsTool`；只读调用走完整安全链后短时同步采集，状态变更调用返回 `APPROVAL_REQUIRED` 或 `QUEUED`，复用 Approval、Execution、Worker 和 Audit。

### 7. 可验证审计

事件按 Trace 组织，Canonical Event 使用 HMAC-SHA256、sequence、previousHash 和 keyId 形成签名链。最新链头通过同事务 Outbox、Claim、退避和稳定 Anchor ID 发送到部署方外部不可变系统。

## 五、技术架构

```text
SafeOps Console / REST / MCP Host
  -> JWT / Actor / Role / Scope / Permission
  -> Planner + RAG
  -> Tool Registry
  -> Schema / Intent / Arguments / Policy
  -> Read-only Restricted Executor
     or Approval / Lease / Persistent Execution / Worker / Remote Executor
  -> Verifier
  -> Signed Audit / Anchor Outbox / Prometheus
```

主要技术：

| 层次 | 技术 |
| --- | --- |
| 后端 | Java 21、Spring Boot 3.3.5、Maven |
| MCP | MCP Java SDK 2.0.0、Streamable HTTP、stdio |
| 数据 | PostgreSQL/H2、Flyway V1-V8 |
| RAG | Milvus Java SDK、HNSW、IVF_FLAT、OpenAI-compatible Embedding |
| 安全 | Spring Security Resource Server、JWT、HMAC-SHA256、Action Hash |
| 前端 | React、TypeScript、Vite、OIDC Authorization Code + PKCE |
| 运维 | Micrometer、Prometheus、Docker Compose、GitHub Actions、CodeQL |

## 六、核心创新

### 创新一：MCP 与原生安全域统一

不是为 MCP 另写一套“快捷执行”逻辑，而是让 MCP 复用相同的身份、RBAC、Tool Registry、Intent、Policy、Approval、Execution、Verifier 和 Audit。编译产物架构测试保证协议层无法直接获取 Tool 执行能力。

### 创新二：OS 感知的固定能力模型

把任意 Shell 转换为固定 Operation ID，既保留进程、网络、日志、服务和资源的实时感知，又将命令面限制在可审计 Catalog 中。能力缺失时返回 `CAPABILITY_UNAVAILABLE`，不回退到任意 Shell。

### 创新三：审批后仍不直接执行

传统系统审批后同步执行，本项目审批后只生成一次性 Lease，随后创建持久 Execution，由 Worker 异步领取。这使重复请求、连接中断、进程崩溃和人工恢复具有明确状态。

### 创新四：确定性意图与参数分层

Schema 处理结构，Intent 处理危险语义，Argument Validator 处理依赖条件，Policy 处理业务风险。每层短路并输出稳定规则 ID，便于测试、解释和审计。

### 创新五：从日志升级为证据链

执行结果包含 Evidence Hash，审计事件形成 HMAC 链，链头进入 Durable Outbox。系统明确区分“仓库内可检测篡改”和“部署外部见证后抵抗数据库整体重写”，避免夸大安全能力。

## 七、功能清单

### 智能规划与知识

- Rule Planner、Fake LLM、OpenAI-compatible LLM。
- Keyword/Vector RAG。
- In-memory/Milvus Vector Store。
- HNSW、IVF_FLAT、AutoIndex。
- 安装级知识域与权限守卫。

### OS 感知

- 进程列表、详情、树、端口归属和开放文件。
- 监听端口、连接、Socket Owner、网卡、路由和 DNS。
- 服务日志、系统错误、启动错误和内核事件。
- 服务状态、失败服务、依赖和属性。
- CPU、负载、内存、磁盘、inode 和挂载点。

### 安全执行

- Tool Schema 与显式 MCP Allowlist。
- 20 条版本化 Intent Safety 规则。
- Approval、Action Hash、Lease。
- Persistent Execution、Idempotency、Claim、Heartbeat、Cancellation、Recovery。
- Local Read-only 与 Remote Validating Executor 边界。
- Verifier 与结构化 Evidence。

### 身份与审计

- JWT issuer/audience/time/signature 校验。
- Actor、Role、Permission。
- MCP Scope 与 Session 绑定。
- HMAC Audit Chain、Key Rotation、Integrity Check。
- Anchor Outbox、Metrics、Health、Alert。

## 八、三条核心演示

### A. OS 感知

MCP 调用 `inspect_resources`、`inspect_network` 或 `inspect_logs`，返回结构化证据和 `safeops://contexts/{traceId}/evidence`。相同幂等键重放不重复调用 Executor。

### B. 审批执行

MCP 请求 `restart_service`，第一次返回 `APPROVAL_REQUIRED`；人工批准后重放返回 `QUEUED`，并只创建一个持久 Execution。

### C. 危险拒绝

输入带换行和 `rm -rf /` 的服务名，返回 `DENIED` 和规则 ID；不创建 Approval、不创建 Execution、不调用 Executor。

## 九、测试与验收证据

2026-07-15 最终本地验收：

| 检查 | 结果 |
| --- | --- |
| `mvn -B verify` | BUILD SUCCESS；528 tests；0 failures；0 errors；6 skipped |
| MCP HTTP E2E | A/B/C 三个场景全部通过 |
| MCP stdio Smoke | 真实 Java 子进程 initialize/ping/tools/list 通过，stdout 无日志污染 |
| Intent Safety | 17/17 通过 |
| Remote Executor validation | 请求绑定、主机与执行 ID、签名、输出上限测试通过 |
| 前端 lint/typecheck | 通过 |
| Vitest | 2/2 通过 |
| Vite production build | 通过 |
| `npm audit` | 0 vulnerabilities |
| Compose 静态解析 | Demo、Milvus、Production 通过 |
| `git diff --check` | 通过 |

最终 JAR：

```text
Size: 68,202,488 bytes
SHA-256: 8DE6278266B791ABC569CE81158C2BE7990106B9C8538B02CD319D151839C795
```

6 个 skipped 的诚实边界：

- 2 个需要显式 Milvus 环境的集成测试。
- 3 个需要 Docker 的 PostgreSQL Approval 并发测试。
- 1 个需要 Docker 的 PostgreSQL MCP Invocation 并发测试。

测试源码存在，但本机 Docker daemon 不可用，因此不能把 skipped 报告为已通过。CI/专用集成环境应跑到 0 skipped。

## 十、与普通 AIOps Agent 的差异

| 对比项 | 普通 Demo Agent | QilingOS SafeOps Agent |
| --- | --- | --- |
| 命令模型 | LLM 生成 Shell | 固定 Tool、Schema、Operation ID、argv |
| 权限 | 应用账户直接执行 | Role/Permission/Approval/Remote Executor |
| 高风险动作 | 同步执行或简单确认 | Action Hash、Lease、Persistent Execution |
| 重试 | 失败后自动重试 | 按幂等等级恢复，不确定动作人工处理 |
| MCP | 直接映射函数 | 复用完整安全链、Session、Scope、Resource |
| 审计 | 文本日志 | HMAC Chain、Key ID、Outbox、外部 Anchor SPI |
| RAG | 检索结果直接影响执行 | RAG 始终是不可信上下文 |
| 生产配置 | 弱配置仍启动 | 缺少关键外部边界时 fail-close |

## 十一、应用价值

- 降低大模型进入系统运维后的误操作与提权风险。
- 将企业已有运维动作标准化为可发现、可治理的 MCP Tool。
- 为国产操作系统智能运维提供可迁移的插件与执行框架。
- 通过 RBAC、Approval、Audit 满足多人协作和合规审计需求。
- 通过 Persistent Execution 和 Recovery 提高故障场景下的可恢复性。

## 十二、部署与扩展

本地 Demo 使用 H2、内存 RAG 和受控只读能力。生产启用 `prod,jwt-auth,postgres,mcp-http`，并要求部署方提供：

1. 受控 PostgreSQL 和独立迁移/应用账户。
2. HTTPS OIDC/JWKS 与短期 JWT。
3. mTLS Remote Executor、远端持久幂等和签名证据。
4. Redis/Bucket4j 等分布式 RateLimiter。
5. KMS/Vault AuditKeyProvider。
6. 外部不可变 AuditAnchorPublisher。
7. TLS Gateway、Prometheus、网络策略和 Secret Manager。

系统采用 SPI 和 Profile 扩展，不会在缺少外部边界时伪装成生产可用。

## 十三、当前边界与后续路线

项目已经完成比赛级功能闭环和自动化验收，但不宣称以下能力已经由本地环境证明：

- 宿主副作用严格恰好一次。
- 没有外部 Anchor 时的绝对不可篡改。
- 多副本分布式限流适配器已交付。
- 生产吞吐、p95/p99、RTO/RPO 已测量。
- 本机 Docker 不可用时的 PostgreSQL/Milvus 真实集成成功。

后续路线：

```text
Docker CI 0 skipped
  -> mTLS Remote Executor 实机故障测试
  -> KMS/Vault 与 Immutable Anchor
  -> Distributed Rate Limit
  -> OpenTelemetry / Dashboard
  -> Load / Soak / Chaos / DR
  -> Kubernetes / Helm / SBOM / Image Signing
```

## 十四、答辩总结

> 本项目没有追求让 AI 获得更大的系统权限，而是把 AI 限制在更可靠的工程边界内。RAG 提供知识，LLM 生成计划，MCP 提供标准接入，最终执行权由确定性安全规则、人类审批、最小权限 Executor、Verifier 和签名审计共同掌握。
