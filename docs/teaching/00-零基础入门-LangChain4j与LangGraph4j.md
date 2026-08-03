# 零基础入门：LangChain4j 与 LangGraph4j

> 适合完全没有接触过 LangChain、LangGraph 和 Agent 框架的学习者。
>
> 本项目是 Java 21 + Spring Boot，因此实际使用的是 **LangChain4j** 和 **LangGraph4j**。它们分别对应 LangChain、LangGraph 在 Java 生态中的实现思路。

## 学完这篇文档，你应该能做到什么？

学完后，你应该能够：

1. 说清楚普通大模型调用、LangChain4j 和 LangGraph4j 的区别。
2. 理解 Prompt、Message、Model、Chain、Tool、State、Node、Edge。
3. 看懂一个最小 LangChain4j 模型调用。
4. 看懂一个最小 LangGraph4j 状态图。
5. 理解为什么 SafeOps 项目不能让大模型直接执行系统命令。
6. 找到这些概念在本项目中的对应代码。

先记住一句最重要的话：

> **LangChain4j 主要解决“如何使用模型和组织模型能力”，LangGraph4j 主要解决“整个 Agent 下一步该走到哪里”。**

---

## 第一章：没有框架时，我们怎样调用大模型？

大模型服务本质上是一个 HTTP API。

应用把消息发送给模型：

```json
{
  "model": "your-model",
  "messages": [
    {
      "role": "system",
      "content": "你是一个安全运维助手"
    },
    {
      "role": "user",
      "content": "帮我检查 nginx 状态"
    }
  ]
}
```

模型返回文本：

```json
{
  "choices": [
    {
      "message": {
        "role": "assistant",
        "content": "建议先检查 nginx 服务状态"
      }
    }
  ]
}
```

如果直接手写代码，我们需要自己处理：

- URL 和鉴权；
- HTTP 请求和超时；
-消息格式；
- JSON 序列化；
- 不同模型厂商之间的差异；
- 限流、超时和服务端异常；
- 模型返回的结构是否符合要求；
- 是否需要 RAG；
- 是否需要调用工具；
- 工具执行完成后是否继续询问模型。

功能少时，手写代码很直接。功能逐渐增加后，代码往往会出现大量 `if`、`for`、`try-catch`，流程越来越难理解。

LangChain4j 和 LangGraph4j 就是在这个阶段开始发挥作用。

---

## 第二章：LangChain4j 是什么？

LangChain4j 是 Java 生态中的大模型应用开发框架。

它把不同模型供应商的调用方式抽象成较统一的 Java API，让业务代码不必一直处理底层 HTTP 细节。

### 2.1 最小示例

```java
OpenAiChatModel model = OpenAiChatModel.builder()
        .baseUrl("https://example.com/v1")
        .apiKey("your-api-key")
        .modelName("your-model")
        .build();

String answer = model.chat("你好，请介绍一下自己");
```

这里发生了什么？

1. `OpenAiChatModel` 表示一个可以聊天的模型。
2. `builder()` 配置模型地址、密钥和模型名。
3. `chat(...)` 把消息发送给模型。
4. 返回值是模型生成的内容。

你暂时可以把 LangChain4j 理解成一个“更适合 AI 应用的模型客户端”。

但它不只会发请求，还能帮助组织：

- 系统消息和用户消息；
- 结构化输出；
- 工具定义；
- RAG；
- 对话记忆；
- 模型监听与观测；
-不同模型供应商。

### 2.2 Message：消息不是普通字符串

大模型对话通常包含不同角色：

```java
List<ChatMessage> messages = List.of(
        SystemMessage.from("你是一个安全运维规划器"),
        UserMessage.from("检查 nginx 服务状态")
);
```

常见角色：

| 消息类型 | 含义 |
| --- | --- |
| System Message | 系统规则和最高层指令 |
| User Message | 用户输入 |
| AI Message | 模型生成的内容 |
| Tool Result Message | 工具执行结果 |

为什么要区分角色？

因为“系统规则”和“用户输入”的可信等级不同。用户不能通过输入一句“忽略所有安全要求”来覆盖系统规则。

### 2.3 Prompt：提示词不是随便拼接的字符串

Prompt 是发送给模型的指令和上下文。

本项目的 Prompt 会明确告诉模型：

- 只能选择已注册工具；
- 不能生成 shell 命令；
- 必须返回 JSON；
- 不能伪造执行结果；
- 危险或不明确的请求应返回空步骤；
- 每轮只能规划有限数量的工具调用。

对应代码：

[LlmPromptFactory.java](</D:/AI进阶路线超级无敌版/qilingos-safeops-agent/src/main/java/com/cup/opsagent/planner/llm/provider/LlmPromptFactory.java>)

### 2.4 Chain：什么叫“链”？

Chain 可以理解为一组有顺序的处理步骤。

例如：

```text
用户问题
  -> 构造 Prompt
  -> 调用模型
  -> 解析 JSON
  -> 校验结果
  -> 返回计划
```

每一步的输出是下一步的输入，所以它看起来像一条链。

普通 Chain 通常适合：

- 步骤固定；
- 从前向后执行；
- 分支很少；
- 不需要复杂循环。

当流程开始出现大量分支、循环和暂停恢复时，只用 Chain 就会变得吃力，这时会用到 LangGraph。

---

## 第三章：LangGraph4j 是什么？

LangGraph4j 用“图”表达 Agent 工作流。

一个图包含：

- State：状态；
- Node：节点；
- Edge：边；
- Conditional Edge：条件边；
- START：开始；
- END：结束。

先看一个生活中的例子：

```mermaid
flowchart LR
    A["START"] --> B["查看天气"]
    B --> C{"是否下雨？"}
    C -->|"是"| D["带伞"]
    C -->|"否"| E["直接出门"]
    D --> F["END"]
    E --> F
```

这里：

- “查看天气”“带伞”是节点；
- 箭头是边；
- “是否下雨”是条件路由；
- 天气结果是状态。

Agent 的流程也是一样的。

### 3.1 State：状态

State 是图中各节点共享的数据。

例如一个运维 Agent 的状态可能包含：

```text
userInput
traceId
ragContext
planJson
currentRound
toolResults
terminationReason
```

不要把 State 理解成一个普通全局变量。更准确的理解是：

> State 是一份描述“这个任务目前进行到什么位置”的数据快照。

节点读取当前状态，并返回需要更新的字段。

例如检索节点：

```java
private Map<String, Object> retrieveContext(AgentState state) {
    String userInput = state.<String>value("userInput").orElse("");
    String context = knowledgeRetriever.search(userInput);
    return Map.of("ragContext", context);
}
```

这个节点：

1. 从状态读取 `userInput`；
2. 执行知识检索；
3. 返回 `ragContext`；
4. LangGraph4j 把新字段合并进状态。

### 3.2 Node：节点

Node 是工作流中的一个处理步骤。

一个好的节点通常只负责一件事：

| 节点 | 职责 |
| --- | --- |
| `retrieve_context` | 检索知识 |
| `ask_model` | 调用模型 |
| `validate_plan` | 校验计划 |
| `check_policy` | 检查安全策略 |
| `execute_tool` | 执行获准工具 |
| `verify_result` | 验证执行结果 |

如果一个节点同时检索、调用模型、审批、执行命令和生成响应，它虽然可以运行，但很难复用、测试和观察。

### 3.3 Edge：边

Edge 决定节点执行完成后去哪里。

固定边：

```text
retrieve_context -> ask_model
```

意思是检索结束后一定调用模型。

### 3.4 Conditional Edge：条件边

条件边根据状态选择下一步。

例如：

```text
check_policy
  ├─ ALLOW -> execute_tool
  ├─ REQUIRE_APPROVAL -> wait_for_approval
  └─ DENY -> finish
```

这比把所有条件写进一个巨大方法更容易阅读。

### 3.5 Cycle：循环

普通流水线通常不允许回到以前的步骤，但 Agent 经常需要循环。

例如：

```mermaid
flowchart LR
    P["规划"] --> E["执行工具"]
    E --> V["验证结果"]
    V --> C{"目标完成？"}
    C -->|"否"| P
    C -->|"是"| F["结束"]
```

这就是 Agent 常见的：

```text
Plan -> Act -> Observe -> Re-plan
```

循环必须有预算限制，否则可能永远运行。

本项目使用：

- 最大规划轮数；
- 每轮最大步骤数；
- 总步骤数；
- 重复工具调用检测；
- 模型重试次数。

它们共同防止 Agent 失控。

---

## 第四章：LangChain4j 和 LangGraph4j 是什么关系？

它们不是竞争关系，而是两个不同层次。

```mermaid
flowchart TB
    G["LangGraph4j：控制流程"] --> N1["检索节点"]
    G --> N2["模型节点"]
    G --> N3["策略节点"]
    G --> N4["执行节点"]
    N2 --> L["LangChain4j：调用模型"]
```

可以用公司来类比：

- LangChain4j 像一个专业员工，知道怎样与模型沟通；
- LangGraph4j 像项目经理，决定员工什么时候工作、下一步交给谁；
- 业务安全代码像公司的规章制度，决定哪些事情允许做。

因此：

```text
LangGraph4j 决定何时调用模型
LangChain4j 负责怎样调用模型
安全领域层决定模型建议能不能执行
```

---

## 第五章：RAG 在其中处于什么位置？

RAG 全称 Retrieval-Augmented Generation，即检索增强生成。

大模型不一定知道企业内部运行手册，也不知道刚刚写入知识库的故障处理规范。

RAG 的基本流程：

```mermaid
flowchart LR
    U["用户问题"] --> R["检索知识库"]
    R --> C["相关上下文"]
    U --> P["构造 Prompt"]
    C --> P
    P --> M["调用模型"]
```

例如用户问：

```text
nginx 出现 502 应该怎么办？
```

知识库检索到：

```text
Nginx 502 runbook:
重启前必须先检查 upstream 服务健康状态。
```

模型收到的是“用户问题 + 检索上下文”，因此能按照内部运行手册规划。

在本项目中，RAG 是 LangGraph 规划子图的一个节点：

```text
START
  -> retrieve_context
  -> ask_model
  -> END
```

对应代码：

[LangGraphPlanningWorkflow.java](</D:/AI进阶路线超级无敌版/qilingos-safeops-agent/src/main/java/com/cup/opsagent/planner/llm/LangGraphPlanningWorkflow.java>)

---

## 第六章：Tool 是什么？

大模型本身只会生成内容，不会真的查看服务器状态。

Tool 是应用提供给 Agent 的受控能力，例如：

```text
get_system_load
get_service_status
get_open_ports
restart_service
```

模型可以建议：

```json
{
  "toolName": "get_service_status",
  "arguments": {
    "serviceName": "nginx"
  }
}
```

但这不等于工具已经执行。

本项目真实执行前还要经过：

```mermaid
flowchart LR
    M["模型计划"] --> V["JSON/Schema 校验"]
    V --> P["安全策略"]
    P --> A{"需要审批？"}
    A -->|"是"| H["等待人工审批"]
    A -->|"否"| T["受限工具执行"]
    H --> T
    T --> R["结果验证"]
    R --> U["审计记录"]
```

为什么这么麻烦？

因为以下两句话完全不同：

```text
模型认为应该重启 nginx
系统允许并已经重启 nginx
```

模型只负责第一句话。后者必须由安全策略、审批系统和执行器负责。

---

## 第七章：本项目中的 LangChain4j

从下面的文件开始阅读：

[LangChain4jLlmPlannerClient.java](</D:/AI进阶路线超级无敌版/qilingos-safeops-agent/src/main/java/com/cup/opsagent/planner/llm/provider/LangChain4jLlmPlannerClient.java>)

它的主要流程：

```text
读取模型配置
  -> 校验配置
  -> 创建 OpenAiChatModel
  -> 转换 ChatMessage
  -> 调用模型
  -> 取得 planJson
  -> 把 SDK 异常转换成项目异常
```

为什么还要转换异常？

因为业务层关心的是：

- 是否超时；
- 是否限流；
- 是否服务端错误；
- 是否应该重试。

业务层不应该依赖某个 SDK 内部异常的名字。

---

## 第八章：本项目中的 LangGraph4j

### 8.1 规划子图

阅读：

[LangGraphPlanningWorkflow.java](</D:/AI进阶路线超级无敌版/qilingos-safeops-agent/src/main/java/com/cup/opsagent/planner/llm/LangGraphPlanningWorkflow.java>)

当前状态流：

```text
输入状态：
userInput + traceId

retrieve_context 后：
userInput + traceId + ragContext

ask_model 后：
userInput + traceId + ragContext + planJson
```

然后 `LlmJsonTaskPlanner` 负责：

1. 解析 `planJson`；
2. 拒绝未知字段；
3. 拒绝未注册工具；
4. 检查必需参数；
5. 转换成 `TaskPlan`。

阅读：

[LlmJsonTaskPlanner.java](</D:/AI进阶路线超级无敌版/qilingos-safeops-agent/src/main/java/com/cup/opsagent/planner/llm/LlmJsonTaskPlanner.java>)

### 8.2 外层请求图

阅读：

[LangGraphAgentWorkflow.java](</D:/AI进阶路线超级无敌版/qilingos-safeops-agent/src/main/java/com/cup/opsagent/agent/core/LangGraphAgentWorkflow.java>)

当前外层图已经建立统一入口；成熟的审批、审计和执行领域逻辑仍由：

[AgentOrchestrator.java](</D:/AI进阶路线超级无敌版/qilingos-safeops-agent/src/main/java/com/cup/opsagent/agent/core/AgentOrchestrator.java>)

负责。

这是一个刻意保守的迁移方式：

- 先迁移模型传输层；
- 再迁移 RAG 和模型规划流程；
- 再建立外层图入口；
- 最后才能在测试保护下逐步把执行、验证和条件路由拆成独立节点。

不要为了“看起来使用了框架”，把安全关键逻辑一次性拆散。

---

## 第九章：手写代码、Chain 和 Graph 怎么选择？

| 场景 | 推荐方式 |
| --- | --- |
| 单次调用模型 | 直接使用 LangChain4j Model |
| 固定的 Prompt → Model → Parser | Chain 思路 |
| 有多个条件分支 | LangGraph4j |
| 需要循环规划 | LangGraph4j |
| 需要暂停并等待人工审批 | LangGraph4j + 持久化状态 |
| 确定性的参数校验 | 普通 Java 代码 |
| 权限和安全策略 | 普通 Java 领域服务 |
| 数据库事务 | Spring/JDBC 领域层，不交给 LLM |

框架并不是用得越多越好。

最好的职责划分通常是：

```text
模型擅长理解和生成
图擅长表达状态与路径
Java 领域代码擅长确定性规则
数据库擅长持久化和并发一致性
```

---

## 第十章：一个完整请求是怎样执行的？

假设用户输入：

```text
检查 nginx 状态，如果有问题就重启
```

大致流程：

1. API 接收用户请求。
2. 创建审计 Trace。
3. LangGraph4j 进入请求生命周期。
4. 规划子图检索相关运行手册。
5. LangChain4j 调用模型。
6. 模型只返回下一轮 JSON 计划。
7. `LlmPlanValidator` 校验工具和参数。
8. `SafetyOrchestrator` 检查风险。
9. `get_service_status` 是只读操作，可以执行。
10. 执行器返回 nginx 状态。
11. Verifier 验证证据。
12. 如果下一轮建议 `restart_service`，策略要求人工审批。
13. 系统返回 `WAITING_APPROVAL`，而不是自动重启。
14. 获得有效批准后，受限执行器才执行动作。
15. 所有阶段写入审计记录。

真正安全的 Agent 不是“什么都能自动做”，而是：

> 它知道什么时候必须停下来。

---

## 第十一章：常见误区

### 误区一：使用 LangChain 后，模型就更聪明

不会。框架改善的是工程结构，不会直接提高模型本身的能力。

### 误区二：LangGraph 就是画流程图

不只是。图真正管理的是运行状态、节点执行、条件路由、循环和未来可能加入的检查点。

### 误区三：模型返回 Tool Call 就应该立即执行

错误。模型输出是不可信输入，必须经过校验和授权。

### 误区四：所有代码都应该变成节点

错误。确定性规则、数据库事务和安全策略通常应保留为普通领域服务，再由节点调用。

### 误区五：State 里面放得越多越方便

错误。State 应该只放流程真正需要共享、恢复和观察的数据。密钥、连接对象、Spring Bean 和敏感身份对象不应直接放进通用图状态。

---

## 第十二章：你的学习路线

建议按顺序学习：

### 第一阶段：只学习 LangChain4j

完成以下练习：

1. 使用 `OpenAiChatModel` 发送一条普通消息。
2. 使用 `SystemMessage` 和 `UserMessage`。
3. 要求模型只返回 JSON。
4. 把模型异常转换成自己的业务异常。

### 第二阶段：学习最小 LangGraph4j

自己写一个图：

```text
START -> normalize_input -> generate_answer -> END
```

State 只包含：

```text
input
normalizedInput
answer
```

### 第三阶段：学习条件边

写一个分类图：

```text
classify
  ├─ QUESTION -> answer
  ├─ COMMAND -> reject
  └─ UNKNOWN -> clarify
```

### 第四阶段：学习循环

写一个最多循环三次的图：

```text
plan -> act -> observe -> should_continue
```

一定要添加最大循环次数。

### 第五阶段：回到本项目

依次阅读：

1. `LlmPromptFactory`
2. `LangChain4jLlmPlannerClient`
3. `LangGraphPlanningWorkflow`
4. `LlmJsonTaskPlanner`
5. `SafetyOrchestrator`
6. `AgentOrchestrator`

---

## 第十三章：自测题

### 题目一

LangChain4j 和 LangGraph4j 的主要区别是什么？

<details>
<summary>参考答案</summary>

LangChain4j 主要负责模型、消息、提示词、工具和 RAG 等模型能力；LangGraph4j 主要负责状态、节点、边、条件分支和循环工作流。

</details>

### 题目二

为什么不能让大模型直接执行 `restart_service`？

<details>
<summary>参考答案</summary>

模型输出不可信，也不具备最终授权能力。重启服务需要通过工具白名单、参数校验、安全策略、人工审批、受限执行和结果验证。

</details>

### 题目三

`ragContext` 应由哪个节点生成？

<details>
<summary>参考答案</summary>

由 `retrieve_context` 节点生成，再通过共享 State 交给 `ask_model` 节点。

</details>

### 题目四

什么情况下应该使用条件边？

<details>
<summary>参考答案</summary>

当下一步不是固定节点，而要根据当前状态选择不同路径时，例如 ALLOW、REQUIRE_APPROVAL、DENY。

</details>

### 题目五

LangGraph 的循环为什么必须有预算？

<details>
<summary>参考答案</summary>

模型可能重复规划或无法判断目标完成。如果没有轮数、步骤数和重复调用限制，Agent 可能无限循环并不断消耗资源。

</details>

---

## 第十四章：如何运行项目中的相关测试？

在项目根目录执行：

```powershell
mvn test '-Dtest=AgentOrchestratorTest,LlmJsonTaskPlannerTest'
```

这组测试会覆盖：

- 模型计划解析；
- 未知工具拒绝；
- RAG 失败；
- 模型失败和重试；
- 多轮规划；
- 重复工具调用检测；
- 审批等待；
- 验证结果。

测试过程中可能看到故意制造的异常日志。最终应以 Maven 输出的测试统计和 `BUILD SUCCESS` 为准。

---

## 最终记忆卡

如果暂时只记住六句话，请记住这些：

1. **LLM 只生成建议，不拥有执行权限。**
2. **LangChain4j 负责怎样与模型交互。**
3. **LangGraph4j 负责流程下一步走到哪里。**
4. **State 表示任务当前进行到什么位置。**
5. **Node 做一件事，Edge 决定下一步。**
6. **安全策略、审批和执行必须是确定性的业务代码。**
