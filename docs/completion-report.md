# SafeOps Agent 安全与生产化实施验收报告

日期：2026-07-15

本报告记录本轮实际代码、迁移、测试和运行验证的结果。结论边界是：仓库已经补齐一组关键的安全、并发、持久化、恢复和可观测性控制，但**不构成“严格恰好一次”“绝对不可篡改”或“已经生产就绪”的声明**。外部适配器、真实 PostgreSQL 并发测试、生产形态压测和灾难恢复演练仍是上线阻断项。

## 1. 初始高风险清单

| 优先级 | 初始风险 | 本轮状态 |
| --- | --- | --- |
| P0 | 演示身份可被请求头伪造；JWT issuer/audience/time/权限缺少完整闭环 | 已实现生产 profile 强制 JWT、issuer/audience/HTTPS、签名及时效校验、权限模型、JSON 401/403 和生产 fail-close |
| P0 | 旧版多安全域分区与当前单实例定位不符 | V9 保留历史数据并删除分区列，审批、执行、审计、RAG 和 MCP 统一到安装级安全域 |
| P0 | 审批与租约依赖进程内状态，竞争时可能重复批准/执行 | 已实现数据库条件更新、状态/过期约束、唯一租约和并发测试；真实 PostgreSQL Testcontainers 用例已编写，但本机 Docker 不可用导致跳过 |
| P0 | API 请求线程直接执行宿主命令，崩溃后结果不确定、不可恢复 | 已拆分持久化提交与异步 worker，加入原子 claim、heartbeat、幂等键、取消和人工恢复状态；宿主副作用仍不能与数据库原子提交 |
| P0 | 命令拼接、环境继承、输出/时间/进程树无界 | 已改为固定 argv 模板、输入拒绝、清空环境、并发/时间/输出上限及超时后代进程终止 |
| P1 | 审计仅存储普通记录，DBA 修改无法检测，密钥生命周期不清晰 | 已实现 HMAC 链、序列约束、追加串行化、完整性验证、历史 key ID、挂载密钥提供器和生产本地密钥禁用 |
| P1 | 审计链头没有持久、可重试的外部见证投递 | 已实现 V7 同事务 outbox、锁租约、退避、稳定幂等 anchor ID、健康/指标/告警；仓库未提供真实不可变外部发布器 |
| P1 | API、planner、RAG 和日志可能接受或暴露无界/敏感输入 | 已增加分页上限、深度/节点/字符串/维度上限、request ID 白名单和秘密脱敏；仍需生产日志平台验证 |
| P1 | 单机准入控制不能覆盖多副本 | 已提供有界单机实现和可替换 SPI；生产要求外部分布式实现并在缺失时拒绝启动 |
| P2 | 浏览器长期持有手工 Token，缺少标准登录状态机 | 已实现 OIDC Authorization Code + PKCE、内存 access token、短期 session verifier/state 和安全校验 |
| P2 | 缺少 Prometheus 信号、告警、运行手册和恢复边界 | 已实现低基数指标、健康贡献器、告警规则、候选 SLO 和故障/DR 手册；阈值未经负载测量 |

## 2. 已完成的关键设计与证据

### 身份、授权和单安全域

- `prod` 必须同时启用 `jwt-auth` 和 `postgres`；演示身份配置不允许进入生产。
- JWT 校验 issuer、HTTPS issuer、audience、签名、`exp`、`nbf`、角色和权限；认证/授权错误使用统一 JSON 结构和 request ID。
- 审批、租约、执行、审计、RAG 和 MCP 运行于一个安装级安全域，访问由 RBAC 约束。
- Prometheus 抓取在 JWT 模式需要 `SCOPE_metrics.read`；健康端点不泄露详细内部状态。

### 审批、执行和故障恢复

- 审批只能对 `PENDING` 且未过期记录进行条件更新；approve/approve 与 approve/reject 竞争只有一个成功。
- 执行请求先持久化并返回 `202`；worker 使用数据库 claim/owner/expiry，心跳延长租约。
- 安装级幂等键和租约唯一性返回原执行记录，避免 API 重复提交创建新作业。
- 过期的幂等执行可按策略重试；非幂等不确定执行进入 `RECOVERY_REQUIRED`，只能由有权限的人记录人工判断。
- 本地进程 backend 不能在进程丢失后按 durable execution ID 主动 kill；为此提供 `RemoteExecutionClient` SPI，但未提供生产实现。

这些控制最多提供“数据库任务领取与结果写入的确定性”和“对不确定副作用的保守隔离”，不能证明宿主副作用严格恰好一次。进程可能在副作用成功后、结果持久化前崩溃。

### 审计完整性、密钥和外部锚

- V5/V6 使用 HMAC-SHA256、key ID、sequence/previous hash、唯一约束和 trace 行锁串行追加。
- `AuditKeyProvider` 支持本地演示、只读挂载目录和部署方外部 bean；生产拒绝本地/环境 key。挂载实现限制路径穿越、文件大小、Base64 格式、最小 key 长度和 POSIX 权限，并支持历史 key 验证。
- V7 在审计追加同一事务内更新每条 trace 的最新链头 outbox；迁移会回填 V6 历史 trace 的最新事件。
- worker 使用 `FOR UPDATE SKIP LOCKED`、claim 到期、指数退避和稳定 `anchorId` 发布。发布期间产生新链头不会被旧确认覆盖。
- 外部载荷只含 trace 的 SHA-256 引用，不发送原始标识；指标也不使用 actor/trace/execution 等高基数标签。
- 本地 publisher 仅是测试/开发替代物。`prod` 要求外部 `AuditAnchorPublisher` bean；在外部不可变系统确认前，不能声称抵抗数据库管理员篡改。

### API、RAG、前端和供应链

- 审批、审计和执行列表支持数据库分页，公开 page size 最大 200；OpenAPI 合同已加入测试。
- RAG ingestion 与检索使用安装级知识域，并作为不可信上下文继续经过确定性安全链。
- 前端使用 OIDC PKCE，access token 仅在内存；生产公开 IdP URL 必须是 HTTPS，不使用 client secret。
- 容器以非 root 用户运行；生产 Compose 示例 drop capabilities、`no-new-privileges`、只读根目录、受限 `/tmp` 和资源限额。
- CI 增加 CodeQL、依赖审查和 Dependabot 配置；本地只验证了 YAML/策略合同，未在本地伪造 GitHub 执行结果。

## 3. 数据库迁移与兼容决策

| 版本 | 作用 |
| --- | --- |
| V1 | 初始审批、租约和审计表 |
| V2 | 审批状态机和原子决策约束 |
| V3 | 持久执行、幂等、锁和恢复字段 |
| V4 | 核心资源 tenant 列、约束和索引 |
| V5 | 签名追加式审计事件和 key ID |
| V6 | 审计链头追加串行化 |
| V7 | 最新审计链头的 durable outbox、claim/retry 状态和历史回填 |
| V8 | Tenant 范围的持久 MCP Invocation、幂等身份及 Approval/Execution 关联 |
| V9 | 删除历史分区列，恢复安装级主键和幂等唯一性 |

已测试从 V1-V6 数据迁移到 V8：V7 会为历史 trace 回填最新 sequence/root，V8 以加法方式加入 durable MCP invocation。旧 writer 不会写 anchor outbox 或 MCP invocation，因此不能长期混跑；回滚旧二进制期间必须暂停高风险写入和 MCP 状态变更，或补做经验证的链头回填。不得修改已经发布的 Flyway 文件或手工删除成功历史行。详细步骤见 `docs/database-migrations.md`。

## 4. 最终验证结果

以下结果为 2026-07-15 在 MCP/OS 专项完成后的重新验收：

| 命令/检查 | 结果 |
| --- | --- |
| `mvn -B verify` | BUILD SUCCESS；528 tests，0 failures，0 errors，6 skipped；约 1 分 54 秒；JAR 已生成 |
| MCP Streamable HTTP E2E | 3/3 通过：只读证据、危险拒绝、审批后持久排队 |
| MCP stdio subprocess smoke | 通过：initialize、initialized、ping、tools/list；stdout 无日志污染 |
| Intent Safety | 17/17 通过 |
| `npm run lint` | 成功 |
| `npm run typecheck` | 成功 |
| `npm test -- --run` | 2/2 Vitest tests 通过 |
| `npm run build` | Vite production build 成功 |
| `npm audit` | 0 vulnerabilities |
| `docker compose ... config --quiet` | demo、Milvus、production 三套配置均解析成功；production 使用非秘密占位变量验证 fail-close 合同 |
| Docker runtime smoke | **未执行**：本机 Docker daemon 不可用 |
| `git diff --check` | 通过；只有 Git 的 LF/CRLF 工作区提示，无 whitespace error |

最终 JAR 为 68,202,488 bytes，SHA-256：`8DE6278266B791ABC569CE81158C2BE7990106B9C8538B02CD319D151839C795`。

6 个跳过项不是成功证据：

1. `RagMilvusIvfFlatKnowledgeIntegrationTest`：需要显式启用真实 Milvus 环境。
2. `RagMilvusKnowledgeIntegrationTest`：需要显式启用真实 Milvus 环境。
3. `PostgresApprovalConcurrencyTest`：100 个并发批准者只产生一个租约。
4. `PostgresApprovalConcurrencyTest`：approve/reject 竞争只有一个终态。
5. `PostgresApprovalConcurrencyTest`：100 个 lease consumer 只允许一个消费。
6. `PostgresMcpInvocationConcurrencyTest`：32 个相同 MCP 调用只创建一个持久 Invocation。

H2/JDBC、Flyway V1-V8、MCP HTTP/stdio、Outbox、内存并发和安全边界测试均已通过，但它们不能替代上述真实 PostgreSQL/Milvus 执行。上线门禁必须在可用 Docker 或专用集成环境中把这些测试变为 0 skipped。

## 5. 性能与容量

本轮没有执行生产形态基准、24 小时 soak、故障注入或恢复时间测量，因此容量为**未知**，Prometheus 告警阈值和 SLO 只是候选值。不能据此承诺吞吐、p95/p99 延迟、RTO 或 RPO。上线前需记录硬件、worker 数、数据库规模、命令/RAG mix，并测量 API 延迟、排队时间、连接池/锁竞争、anchor backlog、故障恢复和数据恢复。

## 6. 仍未完成的上线阻断项

| 优先级 | 缺口 | 下一项可验证工作 |
| --- | --- | --- |
| P0 | 宿主副作用与 PostgreSQL 无法原子提交，本地 backend 无 durable active cancellation | 实现 mTLS remote executor、远端持久幂等、capability token、签名结果与按 execution ID 取消；做 crash-window/重放测试 |
| P0 | 本机 Docker 不可用，4 个 PostgreSQL 并发和 2 个 Milvus 测试被跳过 | 在 CI/集成环境启动 Docker，要求 `mvn verify` 0 skipped，并保存 Approval、Lease、MCP Invocation 与 Milvus 竞争证据 |
| P1 | 没有真实 KMS/Vault signer 和不可变外部 anchor publisher | 实现并故障测试外部 bean；验证鉴权、超时、冲突拒绝、重复投递和外部查询 |
| P1 | 没有 Redis/Bucket4j 等多副本 limiter | 实现分布式 `ApiRateLimiter`，测试依赖故障时 fail-close、时钟和突发并发 |
| P1 | RAG 为安装级知识域，缺少 per-principal ACL、删除、过期、重嵌入和 provenance checksum | 扩展 schema/filter/workflow，并在真实 Milvus 上做权限与删除证明 |
| P1 | offset 分页和未版本化 API | 增加 `/api/v1` cursor 合同并保留 page cap |
| P2 | 无 OpenTelemetry exporter、正式 dashboard、压测和 chaos 报告 | 增加 tracing/仪表盘，运行生产形态 soak 和故障演练后校准 SLO/告警 |
| P2 | 前端仅有 OIDC helper 测试，无浏览器 E2E/SSE 恢复测试 | 增加组件和 Playwright 登录、审批冲突、重复执行、token 过期、恢复测试 |
| P2 | 无 Kubernetes/Helm、SBOM、签名 provenance、容器扫描和 license policy | 增加部署及供应链门禁；在真实 CI 留存产物证据 |

## 7. 外部生产依赖

- 受控 PostgreSQL 和独立 migration/application 最小权限角色，PITR 与已演练恢复。
- HTTPS OIDC issuer/JWKS/audience 和可靠时间同步。
- Vault/CSI 只读审计 key mount，或部署方 KMS-backed `AuditKeyProvider`。
- 具备鉴权、超时、幂等和冲突检测的不可变外部 `AuditAnchorPublisher`。
- 多副本共享的分布式 `ApiRateLimiter`。
- Prometheus/告警路由、TLS 终止、网络策略和秘密管理器。
- 生产 LLM/Milvus 依赖及文档级 ACL 支持；高风险执行建议使用 mTLS remote executor。

生产示例会在缺少外部 limiter/publisher 时故意启动失败，这是 fail-close，不是可直接启动的 stock production deployment。

## 8. 全部变更文件

以下列表以本报告生成时的工作树为准；包含先前已有的用户未提交修改，本轮没有替用户执行 reset/checkout。路径均相对于仓库根目录。

### 根目录、CI、部署和文档

- `.env.example`
- `.github/dependabot.yml`
- `.github/workflows/java-ci.yml`
- `.github/workflows/web-console-ci.yml`
- `.github/workflows/security-ci.yml`
- `Dockerfile`
- `README.md`
- `docker-compose.milvus.yml`
- `docker-compose.production.example.yml`
- `deploy/observability/prometheus-alerts.yml`
- `docs/api.md`
- `docs/completion-report.md`
- `docs/database-migrations.md`
- `docs/openapi.yaml`
- `docs/operations.md`
- `docs/production-readiness.md`
- `docs/security-model.md`
- `pom.xml`

### 后端主代码

- `src/main/java/com/cup/opsagent/agent/core/AgentOrchestrator.java`
- `src/main/java/com/cup/opsagent/agent/model/AgentRequest.java`
- `src/main/java/com/cup/opsagent/api/AgentController.java`, `ApiErrorResponse.java`, `ApprovalController.java`, `AuditController.java`, `ExecutionController.java`, `GlobalApiExceptionHandler.java`, `PageParameters.java`, `PageResponse.java`, `RagKnowledgeController.java`, `RequestCorrelationFilter.java`, `SystemStatusController.java`
- `src/main/java/com/cup/opsagent/approval/ActionHasher.java`, `ApprovalRecord.java`, `ApprovalRepository.java`, `ApprovalService.java`, `ApprovedActionExecutor.java`, `ExecutionLease.java`, `InMemoryApprovalRepository.java`, `JdbcApprovalRepository.java`
- `src/main/java/com/cup/opsagent/audit/AuditAnchor.java`, `AuditAnchorConfiguration.java`, `AuditAnchorOutboxEntry.java`, `AuditAnchorOutboxRepository.java`, `AuditAnchorPublisher.java`, `AuditAnchorPublisherHealthIndicator.java`, `AuditAnchorWorker.java`, `AuditEvent.java`, `AuditEventType.java`, `AuditHasher.java`, `AuditIntegrityService.java`, `AuditKeyConfiguration.java`, `AuditKeyProvider.java`, `AuditLogService.java`, `AuditSigningKey.java`, `AuditTrace.java`, `AuditTraceRepository.java`, `InMemoryAuditAnchorOutboxRepository.java`, `InMemoryAuditAnchorPublisher.java`, `InMemoryAuditTraceRepository.java`, `JdbcAuditAnchorOutboxRepository.java`, `JdbcAuditTraceRepository.java`, `LocalAuditKeyProvider.java`, `MountedFileAuditKeyProvider.java`
- `src/main/java/com/cup/opsagent/auth/Actor.java`, `ActorMethodArgumentResolver.java`, `ActorResolver.java`, `ActorWebMvcConfig.java`, `ApproverPolicy.java`, `DemoSecurityConfiguration.java`, `InvalidActorClaimsException.java`, `JsonSecurityErrorWriter.java`, `JwtAudienceValidator.java`, `JwtSecurityConfiguration.java`, `Permission.java`, `ProductionConfigurationGuard.java`, `Role.java`, `SafeOpsAuthProperties.java`
- `src/main/java/com/cup/opsagent/execution/ExecutionBackend.java`, `ExecutionBackendConfiguration.java`, `ExecutionCoordinator.java`, `ExecutionOutcome.java`, `ExecutionRecord.java`, `ExecutionRepository.java`, `ExecutionSchedulingConfiguration.java`, `ExecutionStatus.java`, `ExecutionWorker.java`, `InMemoryExecutionRepository.java`, `JdbcExecutionRepository.java`, `LocalExecutionBackend.java`, `RecoveryResolution.java`, `RemoteExecutionClient.java`
- `src/main/java/com/cup/opsagent/executor/CommandRunner.java`, `ProcessBuilderProcessLauncher.java`
- `src/main/java/com/cup/opsagent/observability/AuditAnchorMetricsBinder.java`, `ExecutionMetricsBinder.java`, `ExecutionWorkerHealthIndicator.java`, `MicrometerOpsMetrics.java`, `OpsMetrics.java`
- `src/main/java/com/cup/opsagent/planner/TraceAwareTaskPlanner.java`
- `src/main/java/com/cup/opsagent/planner/llm/LlmJsonTaskPlanner.java`
- `src/main/java/com/cup/opsagent/planner/llm/provider/LlmProviderProperties.java`, `LlmSafeLogSanitizer.java`
- `src/main/java/com/cup/opsagent/planner/llm/provider/dto/OpenAiChatCompletionRequest.java`
- `src/main/java/com/cup/opsagent/rag/AuditedRagAugmentor.java`, `InMemoryKnowledgeRetriever.java`, `KnowledgeIngestionService.java`
- `src/main/java/com/cup/opsagent/ratelimit/ApiRateLimitInterceptor.java`, `ApiRateLimiter.java`, `InMemoryApiRateLimiter.java`, `RateLimitConfiguration.java`, `RateLimitDecision.java`, `RateLimitExceededException.java`, `RateLimitKey.java`, `RateLimitPolicy.java`
- `src/main/java/com/cup/opsagent/safety/validation/ServiceNameValidator.java`
- `src/main/java/com/cup/opsagent/tool/core/OutputSensitivity.java`, `ToolDefinition.java`, `ToolExecutionFailureCode.java`, `ToolIdempotency.java`

### 配置和迁移

- `src/main/resources/application-jwt-auth.properties`
- `src/main/resources/application-postgres.properties`
- `src/main/resources/application-prod.properties`
- `src/main/resources/application.properties`
- `src/main/resources/db/migration/V2__approval_state_machine_constraints.sql`
- `src/main/resources/db/migration/V3__persistent_execution_jobs.sql`
- `src/main/resources/db/migration/V4__tenant_bound_core_resources.sql`
- `src/main/resources/db/migration/V5__signed_append_only_audit_events.sql`
- `src/main/resources/db/migration/V6__serialize_audit_appends.sql`
- `src/main/resources/db/migration/V7__audit_anchor_outbox.sql`

### 后端测试

- `src/test/java/com/cup/opsagent/api/AgentControllerWebTest.java`, `ApprovalControllerWebTest.java`, `AuditControllerWebTest.java`, `ExecutionControllerWebTest.java`, `GlobalApiExceptionHandlerTest.java`, `JwtAuthenticationWebTest.java`, `OpenApiContractTest.java`, `PageParametersTest.java`, `RagProviderExceptionWebTest.java`, `RequestCorrelationFilterTest.java`
- `src/test/java/com/cup/opsagent/approval/ActionHasherSecurityTest.java`, `ApprovalRepositoryContractTest.java`, `ApprovalServiceTest.java`, `ApprovedActionExecutorTest.java`, `PostgresApprovalConcurrencyTest.java`
- `src/test/java/com/cup/opsagent/audit/AuditAnchorMigrationUpgradeTest.java`, `AuditAnchorWorkerTest.java`, `AuditHmacIntegrityTest.java`, `AuditIntegrityServiceTest.java`, `AuditSensitiveDataTest.java`, `AuditTraceRepositoryContractTest.java`, `InMemoryAuditAnchorOutboxRepositoryTest.java`, `JdbcAuditAnchorOutboxRepositoryTest.java`, `MountedFileAuditKeyProviderTest.java`
- `src/test/java/com/cup/opsagent/auth/ActorMethodArgumentResolverTest.java`, `ActorResolverTest.java`, `ApproverPolicyTest.java`, `JwtAudienceValidatorTest.java`, `JwtValidationPolicyTest.java`, `ProductionConfigurationGuardTest.java`
- `src/test/java/com/cup/opsagent/execution/ExecutionCoordinatorTest.java`, `ExecutionWorkerTest.java`, `InMemoryExecutionRepositoryTest.java`, `JdbcExecutionRepositoryTest.java`
- `src/test/java/com/cup/opsagent/executor/CommandTemplateRegistryTest.java`
- `src/test/java/com/cup/opsagent/observability/ExecutionMetricsBinderTest.java`, `ExecutionWorkerHealthIndicatorTest.java`, `MicrometerOpsMetricsTest.java`, `PrometheusAlertRulesTest.java`, `SecurityWorkflowContractTest.java`
- `src/test/java/com/cup/opsagent/planner/llm/LlmJsonTaskPlannerTest.java`
- `src/test/java/com/cup/opsagent/planner/llm/provider/LlmProviderPropertiesTest.java`, `LlmSafeLogSanitizerTest.java`, `OpenAiCompatibleLlmPlannerClientTest.java`
- `src/test/java/com/cup/opsagent/rag/AuditedRagAugmentorTest.java`, `InMemoryKnowledgeRetrieverTest.java`
- `src/test/java/com/cup/opsagent/ratelimit/ApiRateLimitInterceptorTest.java`, `InMemoryApiRateLimiterTest.java`

### Web Console

- `web/.env.example`
- `web/README.md`
- `web/package-lock.json`
- `web/package.json`
- `web/src/api/client.ts`
- `web/src/api/types.ts`
- `web/src/app/App.tsx`
- `web/src/app/layout/ShellLayout.tsx`
- `web/src/auth/AuthProvider.test.ts`
- `web/src/auth/AuthProvider.ts`
- `web/src/i18n/ConsoleLocaleProvider.tsx`
- `web/src/pages/approvals/ApprovalCenterPage.tsx`
- `web/src/pages/settings/SettingsPage.tsx`
- `web/src/styles/globals.css`

## 9. 下一优先级

下一阶段先完成可运行的外部依赖证明，而不是继续扩 UI：在具备 Docker 的 CI 中执行 PostgreSQL/Milvus 测试到 0 skipped；随后实现 remote executor、分布式 limiter、KMS key provider 和不可变 anchor publisher，并围绕网络超时、重复投递、崩溃窗口、权限撤销和灾难恢复编写集成/故障测试。完成这些证据前，发布说明必须继续保留本报告中的限制措辞。
