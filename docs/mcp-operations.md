# MCP 运维插件化与安全运行手册

## 已实现范围

本仓库使用 MCP Java SDK `2.0.0`，服务端首选协议版本为 `2025-11-25`，同时兼容
`2025-06-18` 和 `2025-03-26`。已实现 `initialize`、`notifications/initialized`、`ping`、
`tools/list`、`tools/call`、`resources/list`、`resources/read` 和
`notifications/cancelled`。

Transport 分为两个互斥使用场景：

- `mcp-http`：生产入口，路径默认为 `/mcp`，使用 Streamable HTTP 和经过验证的 JWT。
- `mcp-stdio`：本机受控开发入口；stdout 只写 MCP 帧，应用日志写 stderr；`prod` 会拒绝启动。

注册表显式允许 9 个 MCP Tool：八个只读感知 Tool `inspect_process`、`inspect_network`、
`inspect_logs`、`inspect_services`、`inspect_resources`、`inspect_filesystem`、
`inspect_containers`、`inspect_security`，以及需要审批的 `restart_service`。
stdio 的本地 Operator 身份只会发现其业务权限允许的八个只读 Tool。
任何新 Tool 的 `mcpExposed` 默认为 `false`，即使误设为 `true`，未进入服务端固定
allowlist 也无法注册。

新增的三类工具仍然只接受枚举操作，不接受任意命令：

| Tool | 固定操作 | 关键边界 |
|---|---|---|
| `inspect_filesystem` | `FILESYSTEMS`、`INODES`、`MOUNTS`、`DIRECTORY_USAGE` | 目录分析只能选择 `VAR/OPT/HOME/TMP` 四个服务端固定范围 |
| `inspect_containers` | `LIST`、`HEALTH`、`RESOURCES`、`IMAGES` | 只调用 Docker/Podman 的只读 `ps/stats/image ls`，不提供 exec/cp/logs |
| `inspect_security` | `LOGIN_FAILURES`、`SUDO_ACTIVITY`、`FIREWALL`、`MAC_STATUS` | 日志窗口与行数有上限；防火墙和 MAC 只读，不修改规则或策略 |

加上原五类 OS 感知工具，八个只读 Tool 合计提供 37 个枚举操作；再加审批型
`restart_service`，当前 MCP 可治理能力为 38 个操作。

`IntentSafetyValidator` 当前版本为 `intent-safety/1.0.0`，包含 15 条命令族规则和
5 条输入边界规则，共 20 条确定性规则。风险只能上调，不能由模型或客户端下调。

## 唯一安全链

```text
MCP request
  -> verified actor / role / audience / scope
  -> Tool Registry exposure and business permission
  -> JSON Schema validation
  -> IntentSafetyValidator
  -> conditional Tool argument validation
  -> Policy
  -> Approval and one-time lease when required
  -> durable MCP invocation and persistent execution job
  -> Restricted/Remote execution boundary
  -> Verifier
  -> signed audit timeline and external anchor outbox
```

协议适配器只依赖 `McpToolApplicationService` 和 `McpResourceApplicationService`；架构测试会
扫描编译产物，禁止 `McpProtocolAdapter` 或 `McpServerProtocolFactory` 引用 `OpsTool`。
只读 OS Tool 在安全链通过后同步收集短时上下文，但其内部仍只能提交固定 Operation ID 和
结构化参数给 `RestrictedExecutor`。所有主代码中的进程创建集中在
`ProcessBuilderProcessLauncher`；不存在 shell 字符串拼接入口。

状态变更 Tool 不等待人工审批。第一次调用返回 `APPROVAL_REQUIRED`、`approvalId`、
`actionHash`、过期时间和状态 URI。独立审批人批准后，以同一幂等身份重放调用，服务端消费
一次性 lease 并创建持久 Execution，返回 `QUEUED`。MCP 连接断开不会删除 Execution。

客户端字段 `riskLevel`、`approved`、`actorId`、`roles` 和 `permissions` 不是
身份或授权来源；未知字段会被 Schema 的 `additionalProperties=false` 拒绝。

## OS 感知边界

`OperatingSystemCapabilityDetector` 只探测预定义绝对路径，记录 OS/发行版、systemd、
`/proc`、当前账户以及受支持命令的路径和版本。执行目录使用固定 argv catalog：

- 进程：列表、详情、端口所有者、进程树、开放文件。
- 网络：监听端口、连接、socket owner、网卡、路由、DNS。
- 日志：服务日志、系统错误、启动错误、内核事件；时间、行数、字节数有上限。
- 服务：状态、失败服务、依赖和属性。
- 资源：CPU/负载、内存、磁盘、inode 和挂载点。

`ss` 不可用时只会降级到固定的 `netstat` 模板；`systemctl` 不可用时只会使用受控的
只读替代项。缺少能力返回 `CAPABILITY_UNAVAILABLE`，不会降级为任意命令。输出包含
`collectedAt`、`hostId`、`toolName`、`truncated`、`redacted` 和 `evidenceHash`。

## HTTP 身份、Session 与资源

启动 HTTP MCP 必须同时启用 `jwt-auth,mcp-http`。JWT 校验签名、HTTPS issuer、expiry、
not-before，并要求精确 audience `safeops-mcp`。Actor、Role 和 Permission 只取自验证后的 claims；
`X-Actor-*` 不能覆盖。发现和调用同时检查业务 Permission 与以下 scope：

- `safeops.tools.read`
- `safeops.tools.call`
- `safeops.resources.read`

Session 绑定 actor、scopes、transport 和协议版本，具有空闲/绝对过期、总量和单 Session
并发上限。幂等身份由 actor、session 引用、Tool、Tool version、canonical
arguments/action hash 和可选客户端幂等键共同派生，不只使用 JSON-RPC ID。

资源仅接受固定 URI 模板，并在查询时强制 JWT 身份和业务权限：

- `safeops://approvals/{approvalId}`
- `safeops://executions/{executionId}`
- `safeops://executions/{executionId}/result`
- `safeops://audits/{traceId}`
- `safeops://contexts/{traceId}/evidence`

还提供当前安装的受限列表资源。不存在和无权访问统一返回不可用，避免枚举差异。URI 不会
代理 URL 或本地文件。Execution result 默认 `outputIncluded=false`；当前没有暴露原始
stdout/stderr 的 MCP 权限，因此原始流不会经 Resource 泄漏。

默认限制见 `application-mcp-http.properties`：请求 1 MiB、响应 256 KiB、请求 20 秒、
每 Session 并发 4、空闲 15 分钟、绝对生命期 8 小时。Host 和 Origin 使用显式 allowlist；
反向代理仍需在边界终止 TLS 并清理外部转发头。

## 本地 stdio 与 Inspector

先构建可执行 jar：

```powershell
mvn -B -DskipTests package
```

受控本机 stdio 配置的命令为：

```text
java -jar target/qilingos-safeops-agent-0.1.0-SNAPSHOT.jar --spring.profiles.active=test,mcp-stdio
```

Inspector 0.21.2 要求 Node `>=22.7.5`。以下是本项目实际运行的 smoke 命令：

```powershell
npx --yes --package=@modelcontextprotocol/inspector@0.21.2 -- mcp-inspector --cli -- java -jar target/qilingos-safeops-agent-0.1.0-SNAPSHOT.jar --spring.profiles.active=test,mcp-stdio --method tools/list
npx --yes --package=@modelcontextprotocol/inspector@0.21.2 -- mcp-inspector --cli -- java -jar target/qilingos-safeops-agent-0.1.0-SNAPSHOT.jar --spring.profiles.active=test,mcp-stdio --method resources/list
```

2026-07-14 本地使用 Node `24.14.0` 执行两条命令，均以退出码 0 完成。自动化中的
`McpStdioProcessSmokeTest` 还会逐帧验证 initialize、initialized、ping、tools/list，并确认
stdout 没有日志污染。

Inspector 0.21.2 在本次 Windows 环境曾在 CLI 正常退出后遗留 stdio Java 子进程。运维脚本
应在 Inspector 结束后检查命令行仅属于该测试制品的子进程并清理，避免 jar 被锁；不要使用
按进程名批量终止 Java 的做法。最终 smoke 已确认退出码 0、五个可见 Tool 的完整 Schema，
并清理至该 jar 的遗留进程数为 0。

## MCP Host 示例

Codex 的用户级 `~/.codex/config.toml` 或受信项目 `.codex/config.toml` 可连接本地 stdio：

```toml
[mcp_servers.safeops_local]
command = "java"
args = ["-jar", "C:/opt/safeops/qilingos-safeops-agent-0.1.0-SNAPSHOT.jar", "--spring.profiles.active=mcp-stdio"]
cwd = "C:/opt/safeops"
startup_timeout_sec = 30
tool_timeout_sec = 30
required = true
enabled_tools = ["inspect_process", "inspect_network", "inspect_logs", "inspect_services", "inspect_resources", "inspect_filesystem", "inspect_containers", "inspect_security"]
default_tools_approval_mode = "prompt"
```

生产 Streamable HTTP 使用环境变量传入短期 JWT，不把 token 写进配置：

```toml
[mcp_servers.safeops_production]
url = "https://safeops.example.com/mcp"
bearer_token_env_var = "SAFEOPS_MCP_ACCESS_TOKEN"
startup_timeout_sec = 20
tool_timeout_sec = 30
required = true
default_tools_approval_mode = "prompt"
```

支持 `mcpServers` JSON 的本地 Host（例如采用此格式的 Cursor/Claude 客户端）可使用：

```json
{
  "mcpServers": {
    "safeops-local": {
      "command": "java",
      "args": [
        "-jar",
        "C:/opt/safeops/qilingos-safeops-agent-0.1.0-SNAPSHOT.jar",
        "--spring.profiles.active=mcp-stdio"
      ]
    }
  }
}
```

这些 stdio 示例只用于同机受控账号。生产必须使用 HTTP、短期 JWT 和网络边界，不允许把
stdio Server 包装成公网服务。

## 生产最小权限与失败闭合

参考 compose 已配置只读根文件系统、`no-new-privileges`、drop all capabilities、非
privileged、无 Docker socket，并且 `prod` 在 root、stdio、H2、demo auth、local execution、
本地审计锚或非分布式限流时拒绝启动。

本仓库提供 `RemoteExecutionClient` / `RemoteRestrictedExecutor` 信任边界 SPI，以及
`ValidatingRemoteRestrictedExecutor` 客户端网关。网关在发送前复验完整请求，在接收后校验
host/execution/tool/version/action hash 绑定、输出上限和签名格式，并调用部署方注入的
`RemoteEvidenceVerifier`；任何传输、校验器异常或绑定错误都失败闭合。仓库不伪造某个生产
环境的网络、mTLS、KMS 或宿主授权实现。生产部署必须注入：

1. 一个 `RemoteExecutionClient` Bean，用于审批后有副作用的持久任务；
2. 若感知目标不在 API 主机，注入由 `RemoteRestrictedExecutorTransport`、
   `RemoteEvidenceVerifier` 组成的 `ValidatingRemoteRestrictedExecutor` Bean；
3. executor 端重新校验 operation ID、tool/version、action hash、host、execution ID、
   expiry 和 capability，并返回绑定 execution/action hash 的签名证据；
4. 外部分布式 `ApiRateLimiter` 和不可变介质 `AuditAnchorPublisher`。

没有这些适配器时生产配置应当失败或没有可用执行 Bean，而不是偷偷回落到本地。API/MCP
进程不持有宿主 sudo 密码、私钥或 executor secret。参考 compose 故意只监听
`127.0.0.1:8088`，由独立 TLS 网关暴露。

因此，本仓库可以证明的是数据库约束下的幂等创建、一次性 lease、原子 worker 领取、签名
hash chain 和 anchor outbox；只有在外部 PostgreSQL、远程 executor 与不可变锚发布器完成
部署和故障演练后，系统级“恰好一次”或“不可篡改”表述才成立。网络分区后的不可逆动作进入
`RECOVERY_REQUIRED`，禁止盲目自动重试。

## 验证命令

```powershell
mvn -B test
mvn -B verify
cd web
npm ci
npm run lint
npm run typecheck
npm test
npm run build
```

PostgreSQL 并发测试使用 Testcontainers；Docker daemon 不可用时会明确显示 skipped，不能将
该次运行报告为 PostgreSQL 已验证。关键类包括 `PostgresApprovalConcurrencyTest` 和
`PostgresMcpInvocationConcurrencyTest`。

本次本地验收（2026-07-15）：

- `mvn -B test`：528 tests，0 failures，0 errors，6 skipped；101 个测试类。
- skipped：2 个需显式启用的 Milvus 集成测试、3 个 Docker 不可用的 PostgreSQL 审批竞争
  测试、1 个 Docker 不可用的 PostgreSQL MCP invocation 竞争测试。
- `npm ci`：219 个 package，0 vulnerability；`lint`、`typecheck`、Vitest 2/2 和 Vite 生产
  build 全部通过。
- Inspector 0.21.2 最终 `tools/list` 返回五个当前身份可见 Tool 的完整稳定 Schema；退出码 0。
- 最终 jar SHA-256：`eaba6cce2d44421d7d1674aa1bc30369e8a82411ede600dea83a843652c624c3`；
  遗留 stdio Java 进程数 0；`git diff --check` 通过。
