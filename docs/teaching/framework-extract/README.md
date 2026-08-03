# SafeOps 中的 LangChain4j 与 LangGraph4j：完整提炼代码导读

本目录提炼的是**本项目所有直接依赖 LangChain4j / LangGraph4j 的生产入口**，并逐行标注。它不是另一个可运行的平行 Agent：生产项目仍以 `src/main/java` 中的真实类为唯一实现，避免教学副本和安全链发生漂移。

| 教学文件 | 对应生产代码 | 学习目的 |
| --- | --- | --- |
| `01-LangChain4j-模型客户端-逐行注释.md` | `planner/llm/provider/LangChain4jLlmPlannerClient.java` | 模型、消息、请求参数、供应商差异 |
| `02-LangGraph4j-规划图-逐行注释.md` | `planner/llm/LangGraphPlanningWorkflow.java` | State、节点、边、图的执行 |
| `03-LangGraph4j-Agent循环图-逐行注释.md` | `agent/core/LangGraphAgentWorkflow.java` | 条件边、循环、结束 |
| `04-框架接入安全链-逐行注释.md` | `planner/llm/LlmJsonTaskPlanner.java` | 图如何接回 JSON 校验、工具风险与安全链 |

依赖版本在 `pom.xml`：LangChain4j `1.18.0`、LangGraph4j `1.8.17`。

## 阅读顺序

```mermaid
flowchart LR
    A[01 模型客户端] --> B[02 规划 State 图]
    B --> C[04 JSON 解析与校验]
    C --> D[安全策略 / 审批 / 受限执行]
    E[03 外层 Agent 循环图] --> B
    E --> D
```

注意：模型只生成文本形式的候选计划。`LlmPlanValidator`、`SafetyOrchestrator`、审批、受限执行器和审计仍由确定性业务代码负责；LangGraph 不能替代这些安全边界。
