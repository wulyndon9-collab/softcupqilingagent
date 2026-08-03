# 迁移前后对照：从手写 Agent 到 LangChain4j 与 LangGraph4j

这份文档用于对照学习本项目的两种实现方式。它关注“职责有没有变化”，而不是只看依赖有没有变化。

## 总览

| 关注点 | 迁移前 | 迁移后 |
| --- | --- | --- |
| 模型 HTTP 调用 | `RestClient`、请求/响应 DTO、手写异常映射 | `OpenAiChatModel` 统一模型调用，保留项目领域异常 |
| 提示词 | `LlmPromptFactory` 输出 OpenAI DTO | 同一提示词转换为 LangChain4j `ChatMessage` |
| RAG + 模型顺序 | `LlmJsonTaskPlanner` 内通过 `if` 串行调用 | `LangGraphPlanningWorkflow` 的显式节点与边 |
| Agent 请求入口 | `AgentOrchestrator#handle` 直接进入编排 | 请求先通过 `LangGraphAgentWorkflow` 进入生命周期图 |
| 安全授权 | 策略、审批、审计、执行器 | 不变，仍由领域层控制，不交给框架或模型 |

```mermaid
flowchart LR
  subgraph Before[迁移前]
    A1[Planner] --> B1{RAG 开启?}
    B1 -->|是| C1[检索]
    B1 -->|否| D1[手写 HTTP 请求]
    C1 --> D1
    D1 --> E1[解析 JSON]
  end
  subgraph After[迁移后]
    A2[LangGraph 状态] --> B2[retrieve_context]
    B2 --> C2[ask_model]
    C2 --> D2[LangChain4j OpenAiChatModel]
    D2 --> E2[解析 JSON]
  end
```

## 1. 模型调用：手写传输层 vs LangChain4j

### 迁移前

`OpenAiCompatibleLlmPlannerClient` 负责拼装 `/chat/completions` 请求、添加鉴权头、发送 `RestClient` 请求，并将 HTTP 状态码映射为 `LlmProviderException`。

优点是完全可控；代价是每换一个模型 SDK 或协议细节，都需要自己维护消息格式、超时、JSON 输出和异常分类。

```java
// 旧思路（概念化）
String body = restClient.post()
    .uri("/chat/completions")
    .body(requestDto)
    .retrieve()
    .body(String.class);
```

### 迁移后

`LangChain4jLlmPlannerClient` 创建 `OpenAiChatModel`，将系统消息与用户消息转换为 `ChatMessage`，再以统一 API 请求模型。

```java
// 新思路（项目实际结构的简化版）
OpenAiChatModel model = OpenAiChatModel.builder()
    .baseUrl(properties.getBaseUrl())
    .apiKey(properties.getApiKey())
    .modelName(properties.getModel())
    .responseFormat(ResponseFormat.JSON)
    .build();

String planJson = model.chat(messages).aiMessage().text();
```

注意：项目没有把错误直接暴露为 SDK 异常，而是继续包装成 `LlmProviderException`。所以原有的审计、有限重试与 API 错误语义不会因 SDK 更换而改变。

对应代码：

- 旧实现：[OpenAiCompatibleLlmPlannerClient.java](</D:/AI进阶路线超级无敌版/qilingos-safeops-agent/src/main/java/com/cup/opsagent/planner/llm/provider/OpenAiCompatibleLlmPlannerClient.java>)
- 新实现：[LangChain4jLlmPlannerClient.java](</D:/AI进阶路线超级无敌版/qilingos-safeops-agent/src/main/java/com/cup/opsagent/planner/llm/provider/LangChain4jLlmPlannerClient.java>)

## 2. RAG 与规划：条件分支 vs 状态图

### 迁移前

`LlmJsonTaskPlanner#createPlanJson` 内部通过条件判断决定是否先调用 RAG：

```java
if (!shouldUseRag(traceId)) {
    return llmPlannerClient.createPlanJson(userInput);
}
RagAugmentationResult result = auditedRagAugmentor.augment(traceId, userInput);
return llmPlannerClient.createPlanJson(userInput, result.context());
```

逻辑简单时没有问题；节点变多（检索、重试、人工澄清、工具调用、验证）后，条件分支会分散在方法各处，难以从代码结构看出完整路径。

### 迁移后

`LangGraphPlanningWorkflow` 把相同语义表示为图：

```text
START -> retrieve_context -> ask_model -> END
```

`AgentState` 承载最小共享状态：

```text
userInput, traceId -> retrieve_context -> ragContext
userInput, ragContext -> ask_model -> planJson
```

每个节点仅返回新增或更新的字段。以后添加 `retry_model`、`ask_human` 或 `validate_plan` 时，只需增加节点和边，而不是在一个巨大方法中继续嵌套 `if/for/try-catch`。

对应代码：[LangGraphPlanningWorkflow.java](</D:/AI进阶路线超级无敌版/qilingos-safeops-agent/src/main/java/com/cup/opsagent/planner/llm/LangGraphPlanningWorkflow.java>)

## 3. Agent 控制流：直接调用 vs 图入口

### 迁移前

`AgentOrchestrator#handle` 是请求入口。它在一个方法中完成多轮规划、重复调用检测、工具执行、验证、预算终止和返回响应。

这种写法并不错误，特别适合安全关键逻辑刚开始落地的阶段：调用栈直观，所有终止条件都在一个位置。

### 迁移后

`AgentOrchestrator#handle` 会创建一个短生命周期 `runId`，由 `LangGraphAgentWorkflow` 执行请求生命周期。图状态只传递 `runId`，请求对象、身份和最终响应保留在服务端受控上下文中。

这是为了避免把 `Actor`、审批对象、连接或敏感请求内容序列化进通用图状态或检查点。

当前图提供统一的请求入口和结束节点；`plan_round` 节点调用经过回归测试的领域编排逻辑。图中也预留了 `execute_and_verify` 与条件边，作为下一次把多轮循环拆成细粒度节点时的稳定扩展点。

```mermaid
flowchart LR
  S[START] --> P[plan_round: 当前领域编排]
  P --> F[finish]
  F --> E[END]
  P -. 后续拆分 .-> X[execute_and_verify]
  X -. 条件边 .-> P
```

这不是把安全逻辑删除后“交给图”，而是先建立受控图入口，再逐步拆分无状态的控制流。实际授权仍在 `AgentOrchestrator`、`SafetyOrchestrator` 与 `ApprovalService` 中完成。

对应代码：

- [LangGraphAgentWorkflow.java](</D:/AI进阶路线超级无敌版/qilingos-safeops-agent/src/main/java/com/cup/opsagent/agent/core/LangGraphAgentWorkflow.java>)
- [AgentOrchestrator.java](</D:/AI进阶路线超级无敌版/qilingos-safeops-agent/src/main/java/com/cup/opsagent/agent/core/AgentOrchestrator.java>)

## 4. 哪些内容刻意没有迁移？

以下模块不应被“框架化替换”：

| 模块 | 原因 |
| --- | --- |
| `LlmPlanValidator` | 工具白名单与参数约束是确定性安全规则 |
| `SafetyOrchestrator` | 是否允许执行必须由策略决定，不能由 LLM 或图分支自行决定 |
| `ApprovalService` | 人工批准是业务状态机，需要可审计、可持久化 |
| `RestrictedExecutor` / `VerificationOrchestrator` | 命令受限执行与证据验证是安全边界 |

框架解决的是“如何编排”，不是“什么行为被允许”。这条边界比使用哪一个模型框架更重要。

## 5. 你应该如何判断一次迁移是否成功？

1. 同一请求在迁移前后得到相同或更严格的安全结果。
2. 未注册工具、危险参数和未批准动作仍无法到达执行器。
3. 失败仍能被识别为模型失败、RAG 失败或验证失败，而不是模糊的框架异常。
4. 测试通过：

```powershell
mvn test '-Dtest=AgentOrchestratorTest,LlmJsonTaskPlannerTest'
```

## 6. 下一次阅读代码的顺序

建议按下面顺序阅读，而不是从最大的 `AgentOrchestrator` 开始：

1. `LangChain4jLlmPlannerClient`：模型接口。
2. `LangGraphPlanningWorkflow`：状态与节点。
3. `LlmJsonTaskPlanner`：结构化输出验证。
4. `SafetyOrchestrator`：是否允许。
5. `AgentOrchestrator`：多轮执行和最终响应。

这样你会先理解“模型只能建议”，再理解“系统如何决定是否执行”。
