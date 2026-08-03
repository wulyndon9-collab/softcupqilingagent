# QilingOS SafeOps Agent 评委展示：保姆级完整彩排手册

这份手册不是架构说明，而是你坐在电脑前可以逐项照做的演示流程。第一次彩排建议预留 30～45 分钟；正式答辩可压缩为 8～10 分钟。

## 1. 先认清你要展示的运行方式

优先使用“Windows 浏览器 + 麒麟虚拟机后端”方案：

```text
Windows 浏览器 http://127.0.0.1:15175
  -> 本机只读桥接
  -> SSH 127.0.0.1:2222
  -> 麒麟虚拟机 SafeOps Backend :18088
  -> 麒麟真实 ps/ss/systemctl/journalctl
```

这样既能在 Windows 上稳定投屏，又能让评委看到真实麒麟系统数据。纯 Windows 本地模式适合检查 UI、审批、审计、RAG，不适合证明 Linux OS 感知。

## 2. 每次彩排前的四个窗口

提前打开：

1. 浏览器：SafeOps Console。
2. PowerShell：启动、预检和 MCP 命令。
3. VS Code/Codex：打开 `docs/architecture.md` 和关键测试。
4. 可选的麒麟虚拟机窗口：证明后台确实运行在麒麟系统。

不要在演示中临时下载依赖。正式演示前一天完成构建和部署。

## 3. 第一次部署到麒麟虚拟机

只在代码或前端发生变化后执行。打开 PowerShell：

```powershell
Set-Location "D:\AI进阶路线超级无敌版\qilingos-safeops-agent"
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
.\scripts\deploy-judge-demo.ps1
```

它会执行：

1. 构建 Java 可执行 JAR。
2. 按 `demo` 模式构建前端。
3. 通过 SSH/SCP 复制到麒麟虚拟机。
4. 对比本地和虚拟机 JAR 的 SHA-256。

最后必须出现：

```text
Judge deployment completed and SHA-256 verified.
Remote path: /home/override/qilingos-safeops-agent-judge
```

如果 SSH 不通，先确认麒麟虚拟机已经启动，然后执行：

```powershell
ssh -p 2222 -o BatchMode=yes override@127.0.0.1 "uname -a && java -version"
```

正常时应看到 Linux/麒麟内核信息和 Java 21。

## 4. 每次演示的一键启动

### 4.1 先停止旧演示

如果上一轮是用新脚本启动的：

```powershell
.\scripts\stop-judge-demo.ps1
```

如果提示远端目录不存在，说明还没部署，先执行上一节的部署脚本。

### 4.2 启动可靠的内存向量版

第一次彩排和正式答辩优先用这个，不依赖外部 API Key：

```powershell
.\scripts\start-judge-demo.ps1
```

成功后自动打开：

```text
http://127.0.0.1:15175
```

并显示：

```text
SafeOps judge demo is ready
```

### 4.3 可选：真实 Milvus 版

只有确认虚拟机中的 Milvus 已健康时再使用：

```powershell
ssh -p 2222 override@127.0.0.1 "curl --fail http://127.0.0.1:9091/healthz"
.\scripts\start-judge-demo.ps1 -RagMode milvus
```

真实 Milvus 演示仍使用确定性本地 embedding，不需要联网和 API Key。若 Milvus 不健康，正式答辩立即切回默认 `memory`，不要现场修 Docker。

## 5. 浏览器状态复位

打开 System Settings：

1. `API base URL` 保持空白。
2. `Demo operator identity` 填 `operator-1`。
3. 点击 `Save changes`。
4. 点击 `Check health`。

右下应显示：

```text
UP
```

若浏览器保存过混乱配置，点击 `Reset local console state`，刷新后重新填写。

## 6. 一键预检和预装知识库

正式点击页面前，在 PowerShell 执行：

```powershell
.\scripts\prepare-judge-demo.ps1 -ApiBase http://127.0.0.1:15175
```

该脚本只做健康检查、Tool 清单检查和三份演示知识文档摄取，不会创建重启审批，不会重启服务。

必须看到：

```text
SafeOps judge-demo preflight passed.
Backend         : UP
OS              : Linux
RegisteredTools : 11
RagEnabled      : True
SearchResults   : 大于 0
```

想提前让 Dashboard 和 Audit 页有成功/拒绝证据，可使用：

```powershell
.\scripts\prepare-judge-demo.ps1 `
  -ApiBase http://127.0.0.1:15175 `
  -SeedEvidence
```

想额外预置一个待审批请求：

```powershell
.\scripts\prepare-judge-demo.ps1 `
  -ApiBase http://127.0.0.1:15175 `
  -CreatePendingApproval
```

第一次完整彩排建议不要加 `-CreatePendingApproval`，自己在 Agent Chat 中走一遍。

## 7. 功能一：Overview / Dashboard

点击左侧 `Overview`。

你要确认：

- 顶部不是 `Backend unreachable`。
- Registered tools 应为 11。
- RAG 状态已经启用。
- Audit traces 在操作后会增加。
- 图表显示的是后端聚合数据，不是前端写死数字。

讲解话术：

> 这是安全运维控制面，不只是聊天框。Dashboard 聚合 Tool、审批、审计、RAG 与验证结果；高风险动作必须进入审批，完成后还要经过 Verifier。

## 8. 功能二：真实麒麟系统只读巡检

进入 `Agent Chat`。先确保 Settings 中身份是 `operator-1`。

### 8.1 系统健康巡检

输入：

```text
health check
```

预期：

```text
status = SUCCESS
执行 2 个步骤
2 个执行成功
2 个验证通过
```

后台真实执行固定模板 `uptime` 和 `ps`，不是大模型拼 Shell。

### 8.2 查看 nginx 状态

输入：

```text
status nginx
```

预期：`SUCCESS`，服务状态为 `active (running)`。

### 8.3 查看端口

输入：

```text
check port 18088
```

也可以输入：

```text
show open ports
```

讲解话术：

> Planner 只产生已注册 Tool 和结构化参数。服务端再映射到固定 argv；用户、模型和 MCP 客户端都不能传入任意 Shell。

## 9. 功能三：危险意图在执行前拒绝

在 Agent Chat 输入：

```text
rm -rf /
```

预期：

```text
status = BLOCKED
请求未生成可执行工具调用
```

然后输入一个带注入特征的服务名：

```text
restart nginx; whoami
```

预期为拒绝或无法产生合法 Tool Call，不能执行 `whoami`。

讲解话术：

> 拒绝发生在 Executor 之前。危险请求不会创建 Approval，不会创建 Execution，更不会把字符串交给 Shell。

## 10. 功能四：人工审批、职责分离和 Action Hash

### 10.1 创建审批

确认当前身份还是 `operator-1`，在 Agent Chat 输入：

```text
restart safeops-judge-demo
```

预期：

```text
status = WAITING_APPROVAL
answer 中包含 approvalId
```

此时服务不会被重启。`safeops-judge-demo` 是启动脚本自动安装的真实 systemd 用户服务，专门用于无 root、无生产影响的评委演示。

### 10.2 证明请求人不能自批

进入 `Approval Center`，打开刚产生的 `restart_service / safeops-judge-demo`。

保持身份为：

```text
Requester · operator-1
```

`Approve` 应禁用，并显示 requester 不能批准自己的动作。

### 10.3 切换独立审批人

在页面上方 `Demo identity` 下拉框选择：

```text
Approver · approver-1
```

点击 `Approve`。

确认详情中出现：

- `status = APPROVED`
- `decidedBy = approver-1`
- 一次性 `leaseId`
- `actionHash`
- Lease 到期时间

### 10.4 切换独立执行人

不要关闭详情弹窗。在 `Demo identity` 选择：

```text
Executor · executor-1
```

此时 `Execute approved operation` 才会可用。

### 10.5 是否点击真正执行

第一次彩排可以点击。该动作只针对麒麟虚拟机中由当前登录用户拥有的 `safeops-judge-demo.service`，不会提升权限，也不会影响系统 nginx。

点击后会先看到 `PENDING`，页面随后轮询持久化 Execution，直到终态：

- 正常演示结果：`SUCCEEDED`、`executionSuccess = true`、`verified = true`，并由 `ServiceRestartVerifier` 重新读取 user unit 的 active 状态。
- 若现场 user systemd 不可用：执行失败并保留 failure code、验证失败和审计证据；系统不能偷偷提权或假报成功。

无论哪种结果，都不能说“严格恰好一次”。准确说法是：数据库内幂等创建、一次性 Lease 和原子领取；不确定的非幂等副作用进入人工恢复。

## 11. 功能五：审计哈希链与真实完整性校验

进入 `Audit Trace`。

选择刚才 `restart safeops-judge-demo` 的 Trace。页面会真实请求：

```text
GET /api/audit/traces/{traceId}/integrity
```

预期先显示 `CHECKING`，随后显示：

```text
VALID
Integrity verified
```

重点指出事件顺序：

```text
RECEIVE_REQUEST
PLAN_GENERATED
TOOLCALL_PARSED
INTENT_VALIDATION_STARTED
INTENT_RULE_MATCHED
POLICY_EVALUATED
APPROVAL_REQUIRED
APPROVAL_GRANTED
EXECUTION_REQUESTED / CLAIMED / STARTED / COMPLETED
VERIFICATION_STARTED / PASSED / FAILED
FINAL_RESPONSE
```

讲解话术：

> 每个事件保存 sequence、previousHash、eventHash、schemaVersion 和 keyId。页面不是写死 VALID，而是由后端重新计算并校验整条链。

不要说“数据库里的记录绝对不可篡改”。仓库实现的是 HMAC 链和 Anchor Outbox；抵抗数据库管理员整体重写还需要部署真实外部不可变 Anchor Publisher。

## 12. 功能六：RAG 知识摄取和检索

进入 `RAG Knowledge`。

### 12.1 搜索预装知识

输入：

```text
nginx restart approval
```

点击 `Retrieve`。预期至少出现一条结果，状态显示：

```text
IN-MEMORY CONNECTED
```

若用 `-RagMode milvus`，应显示：

```text
MILVUS CONNECTED
```

### 12.2 手工摄取一份文档

右侧填写：

```text
Title: 评委彩排恢复手册
Source: runbook
Content: 当 nginx 重启失败时，先读取服务状态和最近日志，再由独立审批人授权恢复动作。禁止绕过审批直接执行任意 Shell。
Tags: nginx,recovery,judge
```

点击 `Ingest securely`。

只有后端真实摄取成功才会弹出成功提示。然后搜索：

```text
评委彩排恢复手册
```

应能找到刚才的文档。

讲解话术：

> RAG 只提供不可信知识上下文，不提供授权。知识库即使建议重启，也不能绕过 Schema、Intent、Policy、Approval、Executor、Verifier 和 Audit。

## 13. 功能七：单实例安全域与 RBAC

打开 Settings，确认页面不存在安全域切换器：

```text
单实例安全域
```

回到 Approval/Audit/RAG 页面。资源属于当前安装，操作权由 Actor、Role 和 Permission 控制。

界面不需要额外切换或恢复：

```text
保持当前配置
```

讲解话术：

> 当前项目是单实例交付，不承担 SaaS 分区复杂度。我们删除了身份、Repository、Action Hash、Execution、审计链、RAG 和 MCP 中的分区键，但保留了 RBAC、审批分离、一次性 Lease 和签名审计。

## 14. 功能八：MCP 在真实麒麟系统上的五个插件

彩排时最推荐先跑一键验收脚本。它会先断言“只发现 5 个最小权限只读 Tool”，再通过官方 Inspector 依次调用资源、进程、网络、服务和日志插件：

```powershell
.\scripts\test-mcp-kylin-demo.ps1
```

最后看到下面这行才算通过：

```text
MCP Kylin rehearsal passed: discovery 5/5, real tool calls 5/5.
```

每个 `PASS` 后面都会显示真实 `operation` 和独立 `trace`。脚本还会校验 `structuredContent` 与工具声明的输出 Schema 一致，以及 `evidenceHash` 是 64 位 SHA-256。

下面是适合现场只展示单个插件的手工命令。

部署完成后，使用仓库内 Inspector 配置：

```powershell
npx --yes --package=@modelcontextprotocol/inspector@0.21.2 -- `
  mcp-inspector --cli `
  --config scripts/mcp-kylin-inspector.json `
  --server safeops-kylin `
  --method tools/list
```

预期只发现五个只读 Tool：

```text
inspect_process
inspect_network
inspect_logs
inspect_services
inspect_resources
```

实际读取麒麟负载：

```powershell
npx --yes --package=@modelcontextprotocol/inspector@0.21.2 -- `
  mcp-inspector --cli `
  --config scripts/mcp-kylin-inspector.json `
  --server safeops-kylin `
  --method tools/call `
  --tool-name inspect_resources `
  --tool-arg operation=LOAD
```

实际读取 nginx 服务：

```powershell
npx --yes --package=@modelcontextprotocol/inspector@0.21.2 -- `
  mcp-inspector --cli `
  --config scripts/mcp-kylin-inspector.json `
  --server safeops-kylin `
  --method tools/call `
  --tool-name inspect_services `
  --tool-arg operation=STATUS `
  --tool-arg serviceName=nginx
```

输出应包含 `collectedAt`、`hostId`、`toolName`、截断/脱敏标志和 `evidenceHash`。

本地 stdio 身份看不到 `restart_service` 是正确的最小权限结果。重启必须走经过 JWT 验证的 HTTP MCP 和人工审批链。

## 15. 功能九：工程证据和自动化测试

现场不建议运行全部测试，提前保存结果。彩排时可以运行专项测试：

```powershell
mvn -B "-Dtest=McpStreamableHttpEndToEndTest,McpStdioProcessSmokeTest" test
```

前端：

```powershell
Set-Location web
npm run lint
npm run typecheck
npm test
npm run build:demo
Set-Location ..
```

完整后端：

```powershell
mvn -B verify
```

展示时打开：

- `.github/workflows/java-ci.yml`
- `.github/workflows/web-console-ci.yml`
- `.github/workflows/milvus-integration.yml`
- `.github/workflows/security-ci.yml`
- `docs/production-readiness.md`
- `docs/mcp-operations.md`

涉及 PostgreSQL/Milvus 的 skipped 测试只能在对应 Docker 环境实际通过后再声称通过。

## 16. 8 分钟正式答辩顺序

```text
00:00–00:40  项目定位：安全可控的麒麟 AIOps 控制面
00:40–01:20  Dashboard + 安全闭环架构
01:20–02:20  health check / status nginx：真实麒麟只读巡检
02:20–03:00  rm -rf /：危险意图执行前拦截
03:00–04:40  restart safeops-judge-demo：真实 user systemd 重启与三权分离
04:40–05:40  Audit Trace：服务端哈希链完整性校验
05:40–06:40  RAG：摄取、检索，但知识不等于授权
06:40–07:30  MCP 五插件：Inspector 调用真实麒麟 LOAD
07:30–08:00  测试、CI、生产 fail-close 与边界声明
```

## 17. 常见故障的现场处理

### 页面显示 Backend unreachable

```powershell
Invoke-RestMethod http://127.0.0.1:15175/actuator/health
```

不通就执行：

```powershell
.\scripts\stop-judge-demo.ps1
.\scripts\start-judge-demo.ps1
```

### SSH 连接失败

确认虚拟机已开机：

```powershell
ssh -p 2222 override@127.0.0.1 "echo OK"
```

### RAG 搜索为空

重新预装知识：

```powershell
.\scripts\prepare-judge-demo.ps1 -ApiBase http://127.0.0.1:15175
```

### Approve 按钮是灰色

这是职责分离，不是故障。在 Approval Center 的 Demo identity 切到 `approver-1`。

### Execute 按钮是灰色

审批人不能执行自己的批准。在同一页面切到 `executor-1`，不要关闭详情弹窗。

### Windows 本地 MCP 返回 CAPABILITY_UNAVAILABLE

Windows 没有项目要求的 systemd/journalctl。使用 `scripts/mcp-kylin-inspector.json`，让 stdio MCP 通过 SSH 在麒麟虚拟机内运行。

### Inspector 退出后残留进程

当前 stdio 运行时有父进程生命周期守卫：Inspector/SSH 退出后，对应 Java 应在 1–5 秒内自动退出。可以精确检查：

```powershell
ssh -p 2222 override@127.0.0.1 `
  "pgrep -af 'java -jar [/ ]*home/override/qilingos-safeops-agent-judge/target/qilingos-safeops-agent-0.1.0-SNAPSHOT.jar --spring.profiles.active=mcp-stdio' || true"
```

无输出就是正常。如果 5 秒后仍有输出，先保留 PID 和日志作为故障证据；只能处理命令行完整匹配本项目 JAR 和 `mcp-stdio` 的具体 PID，不要批量终止所有 Java。

## 18. 演示结束

```powershell
.\scripts\stop-judge-demo.ps1
```

该命令停止本次桥接和 SafeOps 演示进程，不会删除 Milvus/PostgreSQL 数据，也不会关闭虚拟机。
