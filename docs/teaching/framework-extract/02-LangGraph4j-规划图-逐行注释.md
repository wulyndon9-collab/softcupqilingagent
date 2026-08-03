# 02：LangGraph4j 规划 State 图（逐行）

生产源码：[LangGraphPlanningWorkflow.java](../../../src/main/java/com/cup/opsagent/planner/llm/LangGraphPlanningWorkflow.java)。这是最适合初学 State 的真实例子：`userInput` 和 `traceId` 进入图，节点依次增加 `ragContext`、`planJson`。

```java
public final class LangGraphPlanningWorkflow { // final：工作流拓扑初始化后不允许被继承改写。

    private static final String RETRIEVE_CONTEXT = "retrieve_context"; // 图中的第一个业务节点名称。
    private static final String ASK_MODEL = "ask_model"; // 图中的第二个业务节点名称。

    private final LlmPlannerClient client; // 节点调用的 LangChain4j 客户端抽象。
    private final RagProperties ragProperties; // RAG 是否启用等配置。
    private final AuditedRagAugmentor ragAugmentor; // 带审计的检索服务。
    private final CompiledGraph<AgentState> graph; // LangGraph4j 编译后的、可 invoke 的状态图。

    public LangGraphPlanningWorkflow( // 构造器接收图节点需要的业务依赖。
            LlmPlannerClient client,
            RagProperties ragProperties,
            AuditedRagAugmentor ragAugmentor
    ) {
        this.client = client; // 保存模型客户端。
        this.ragProperties = ragProperties == null ? new RagProperties() : ragProperties; // 防御 null 配置。
        this.ragAugmentor = ragAugmentor; // 保存 RAG 服务；可为空表示无 RAG。
        try {
            this.graph = new StateGraph<AgentState>(AgentState::new) // LangGraph4j API：声明 State 类型和构造函数。
                .addNode( // LangGraph4j API：注册一个节点。
                    RETRIEVE_CONTEXT, // 节点在图中的名字。
                    AsyncNodeAction.node_async(this::retrieveContext) // 将本类方法包装成异步节点动作。
                )
                .addNode(ASK_MODEL, AsyncNodeAction.node_async(this::askModel)) // 注册模型节点。
                .addEdge(StateGraph.START, RETRIEVE_CONTEXT) // START -> retrieve_context。
                .addEdge(RETRIEVE_CONTEXT, ASK_MODEL) // retrieve_context -> ask_model。
                .addEdge(ASK_MODEL, StateGraph.END) // ask_model -> END。
                .compile(); // LangGraph4j API：校验并编译拓扑，得到可运行图。
        } catch (Exception exception) { // 图定义错误通常发生在启动期。
            throw new IllegalStateException("failed to build LangGraph planning workflow", exception); // 启动失败闭合。
        }
    }

    public String createPlanJson(String userInput, String traceId) { // 图对外唯一入口。
        Map<String, Object> input = new LinkedHashMap<>(); // 初始 State 的增量 Map。
        input.put("userInput", userInput == null ? "" : userInput); // 写入节点会读取的用户输入。
        input.put("traceId", traceId == null ? "" : traceId); // 写入 RAG 审计关联 ID。
        try {
            return graph.invoke(input) // LangGraph4j API：从 START 执行到 END，并把 input 合并成初始 State。
                .flatMap(state -> state.<String>value("planJson")) // 从最终 State 读取 ask_model 写入的字段。
                .orElseThrow(() -> new IllegalStateException("LangGraph planning workflow returned no plan JSON")); // 缺字段即失败。
        } catch (RuntimeException exception) { // 异步节点可能被 CompletableFuture 包装异常。
            Throwable current = exception; // 从最外层异常开始向下找业务根因。
            while (current != null) {
                if (current instanceof LlmProviderException providerException) { // 找到供应商领域异常。
                    throw providerException; // 原样抛出，使上层保留既有重试语义。
                }
                if (current instanceof IllegalStateException stateException) { // 找到图状态错误。
                    throw stateException; // 原样抛出。
                }
                current = current.getCause(); // 继续解包 cause。
            }
            throw exception; // 未识别的异常保持原状。
        }
    }

    private Map<String, Object> retrieveContext(AgentState state) { // Node 签名：输入完整 State，返回 State 增量。
        String traceId = state.<String>value("traceId").orElse(""); // 从 State 读初始 traceId。
        String userInput = state.<String>value("userInput").orElse(""); // 从 State 读初始用户输入。
        if (!ragProperties.isEnabled() || ragAugmentor == null || traceId.isBlank()) { // 无 RAG 的正常降级路径。
            return Map.of("ragContext", ""); // Node 返回增量；框架合并为 state.ragContext。
        }
        RagAugmentationResult result = ragAugmentor.augment(traceId, userInput); // 执行检索并写审计关联。
        return Map.of("ragContext", result.context()); // 只把检索文本写回 State，不授予任何权限。
    }

    private Map<String, Object> askModel(AgentState state) { // 第二个 Node。
        String userInput = state.<String>value("userInput").orElse(""); // 读原始输入。
        String context = state.<String>value("ragContext").orElse(""); // 读前一节点产生的上下文。
        String json = context.isBlank() // 依据 State 分支选择客户端重载。
            ? client.createPlanJson(userInput) // 无 RAG 的模型调用。
            : client.createPlanJson(userInput, context); // 有 RAG 的模型调用。
        return Map.of("planJson", json); // 返回增量，最终 State 多出 planJson。
    }
}
```

State 的实际流动是：

```text
START: { userInput, traceId }
retrieve_context 后: { userInput, traceId, ragContext }
ask_model 后: { userInput, traceId, ragContext, planJson }
END: 调用者读取 planJson
```

`Map.of(...)` 不是替换整个 State，而是节点的**更新补丁**。框架负责合并，因此 `ask_model` 仍能读取最初的 `userInput`。
