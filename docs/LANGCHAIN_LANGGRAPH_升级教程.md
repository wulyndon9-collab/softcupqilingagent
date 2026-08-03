# SafeOps 的 LangChain4j + LangGraph4j 升级教程

本项目是 Java 21 / Spring Boot 服务，因此这里使用 **LangChain4j** 和 **LangGraph4j**：它们分别对应 LangChain 的模型编排能力与 LangGraph 的状态图工作流能力。不是把安全执行权交给模型，而是将模型限定为“提出结构化计划”。

## 新的调用链

```mermaid
flowchart LR
    U[用户请求] --> G1[LangGraph: retrieve_context]
    G1 -->|可选 RAG| G2[LangGraph: ask_model]
    G2 --> LC[LangChain4j OpenAiChatModel]
    LC --> V[LlmPlanValidator]
    V --> P[策略 / 审批 / 审计]
    P --> T[受限工具执行与验证]
```

其中 `retrieve_context` 与 `ask_model` 共享 `AgentState`。状态至少包含 `userInput`、`traceId`、`ragContext` 和 `planJson`；节点只返回增量更新，LangGraph4j 负责合并状态并按边推进。

## 代码对应关系

| 概念 | 本项目位置 | 作用 |
| --- | --- | --- |
| LangChain 模型适配器 | `planner/llm/provider/LangChain4jLlmPlannerClient.java` | 用统一的 `OpenAiChatModel` 调用 OpenAI 或兼容接口 |
| LangGraph 工作流 | `planner/llm/LangGraphPlanningWorkflow.java` | `retrieve_context -> ask_model -> END` 的显式状态图 |
| 输出校验 | `planner/llm/LlmJsonTaskPlanner.java` | 严格 JSON 解析、工具白名单与参数校验 |
| 业务安全边界 | `agent/core/AgentOrchestrator.java` | 仍负责策略、审批、审计、执行和验证 |

## 为什么不直接让 LangChain 调工具

运维类 Agent 的“工具调用成功”不能等同于“允许执行”。本项目保留如下顺序：

1. LLM 只生成 JSON 计划，不能生成 shell 命令。
2. `LlmPlanValidator` 确认工具名和参数符合注册表。
3. `SafetyOrchestrator` 决定允许、阻断或等待审批。
4. 只有受限执行器能真正运行获准动作，并生成审计与验证证据。

这也是把框架接入生产系统时最重要的边界：图负责流程，模型负责建议，领域服务负责授权。

## 读代码练习

从 `LangGraphPlanningWorkflow#createPlanJson` 开始，依次回答：

1. 初始状态为什么要保存 `traceId`？（答案：让 RAG 与审计可关联同一条请求链路。）
2. RAG 未开启时为什么仍写入空的 `ragContext`？（答案：状态形状稳定，`ask_model` 不需要猜测上游节点是否执行。）
3. 若模型返回了未注册工具，在哪一层被拒绝？（答案：`LlmPlanValidator`，发生在执行前。）

## 运行与验证

在项目根目录执行：

```powershell
mvn test '-Dtest=PlannerConfigurationTest,LlmJsonTaskPlannerTest'
```

真实模型模式仍沿用原有安全配置：`ops-agent.planner.mode=llm`，并配置 `ops-agent.llm.base-url`、`api-key` 与 `model`。API Key 必须放在环境变量或未提交的 `.env` 文件中，不能写入代码或教学文档。

## 下一步：把执行轮次也图化

当前升级先把“RAG + 模型规划”迁入图，而现有 `AgentOrchestrator` 保留其成熟的循环、预算与审批语义。下一课可将每轮编排拆成 `plan -> validate -> policy -> execute -> verify -> should_continue` 节点，并用条件边处理 `WAITING_APPROVAL`、`BLOCKED` 与继续规划；迁移时必须保持审批中断和审计事件的 API 契约不变。
