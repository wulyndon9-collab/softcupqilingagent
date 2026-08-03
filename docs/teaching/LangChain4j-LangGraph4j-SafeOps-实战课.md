# LangChain4j 与 LangGraph4j：从普通 Spring 服务到安全 Agent

本课独立阅读，不要求先看项目其他文档。目标不是记住 API，而是理解：**LLM 负责提出建议，系统负责保存状态、授权、执行和追责。**

## 1. 两个框架各解决什么问题？

LangChain4j 解决“怎样稳定地与模型交谈”：统一模型客户端、消息对象、输出格式与模型参数。本项目的 `LangChain4jLlmPlannerClient` 将原先手写 HTTP 请求替换为 `OpenAiChatModel`。

LangGraph4j 解决“下一步由谁决定”：用节点、边和共享状态表示一个可循环的工作流。它不是另一个模型；即使没有模型，审批流、重试流和状态机也适合用图表示。

```mermaid
flowchart TD
  A[用户请求] --> B[LangGraph 外层编排]
  B --> C[LangGraph 规划子图]
  C --> D[retrieve_context]
  D --> E[ask_model / LangChain4j]
  E --> F[JSON + 工具参数校验]
  F --> G[策略 / 审批 / 审计]
  G --> H[受限工具执行]
  H --> I[验证]
```

## 2. 先读最小状态图

打开 `planner/llm/LangGraphPlanningWorkflow.java`。它的状态是一个键值集合：

| 键 | 由谁写入 | 谁读取 |
| --- | --- | --- |
| `userInput` | 入口 | RAG、模型节点 |
| `traceId` | 入口 | RAG 审计节点 |
| `ragContext` | `retrieve_context` | `ask_model` |
| `planJson` | `ask_model` | 图结束后的规划器 |

关键规则：节点只写自己的增量，例如检索节点只返回 `ragContext`。不要把整个对象到处重新组装，否则状态会难以调试，也难以做检查点。

## 3. LangChain4j 适配层

`LangChain4jLlmPlannerClient` 做了四件事：

1. 校验模型配置。
2. 把系统提示词和用户消息转换为 LangChain4j `ChatMessage`。
3. 以 `OpenAiChatModel` 调用模型，并请求 JSON 输出。
4. 将供应商异常转换回项目的 `LlmProviderException`。

最后一步非常重要。业务层应该依赖“超时、限流、服务端错误”这类稳定领域错误，而不是依赖某一个 SDK 的异常类型。这样重试和审计规则不因更换模型供应商而变化。

## 4. 为什么模型不能直接调用工具？

模型产生的只是候选 JSON。真实的执行顺序是：

```text
模型计划 -> LlmPlanValidator -> SafetyOrchestrator
         -> 审批（如需要） -> Restricted Executor -> Verifier
```

因此，即使模型被提示注入诱导，它也不能直接执行 shell 命令；不在 `ToolRegistry` 中的工具名和参数会在执行前被拒绝。

## 5. 如何读外层图

`agent/core/LangGraphAgentWorkflow.java` 是请求生命周期的 LangGraph 入口。它只把 `runId` 放进图状态；实际请求、身份和响应留在服务端短生命周期上下文中。原因是这些对象不应被序列化到通用图状态，也不应意外进入检查点或日志。

这条设计准则可以记成：**图状态存最小可恢复数据，敏感或不可序列化对象存受控上下文。**

## 6. 动手练习

练习一：在 `LangGraphPlanningWorkflow` 增加 `sanitize_input` 节点。它只清理展示文本，不得改变原始审计输入。然后把边改成：

```text
START -> sanitize_input -> retrieve_context -> ask_model -> END
```

练习二：为 `LangChain4jLlmPlannerClient` 写一个测试，断言 `thinkingMode=enabled` 会成为 OpenAI-compatible 请求的扩展参数。

练习三（进阶）：把外层的 `plan -> execute -> verify -> continue` 拆为四个细粒度节点，并将 `WAITING_APPROVAL` 连接到一个中断节点。完成前先为每个现有审计事件写回归测试。

## 7. 验证命令

```powershell
mvn test '-Dtest=AgentOrchestratorTest,LlmJsonTaskPlannerTest'
```

看到 LangGraph 的异常日志不代表测试失败：测试会刻意模拟检索失败、模型失败和重试。判断结果请以 Maven 最后的 `BUILD SUCCESS` 及测试统计为准。
