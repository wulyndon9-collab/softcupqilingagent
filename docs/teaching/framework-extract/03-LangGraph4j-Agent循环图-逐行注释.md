# 03：LangGraph4j Agent 循环图（逐行）

生产源码：[LangGraphAgentWorkflow.java](../../../src/main/java/com/cup/opsagent/agent/core/LangGraphAgentWorkflow.java)。这一层展示“Graph 比线性 Chain 多出的东西”：条件边和回环。

```java
final class LangGraphAgentWorkflow { // 包内可见：只允许 AgentOrchestrator 使用这个控制流类。

    static final String PLAN = "plan_round"; // 规划一轮。
    static final String EXECUTE = "execute_and_verify"; // 执行并验证一轮。
    static final String FINISH = "finish"; // 收口节点。
    static final String ROUTE_PLAN = "PLAN"; // 条件边：回到规划。
    static final String ROUTE_EXECUTE = "EXECUTE"; // 条件边：转执行。
    static final String ROUTE_FINISH = "FINISH"; // 条件边：结束。

    private final CompiledGraph<AgentState> graph; // 编译后的状态图。

    LangGraphAgentWorkflow( // 两个函数由既有 AgentOrchestrator 提供。
            Function<String, String> planRound, // 输入 runId，输出下一个 route。
            Function<String, String> executeRound // 输入 runId，输出下一个 route。
    ) {
        try {
            graph = new StateGraph<AgentState>(AgentState::new) // 创建 StateGraph，State 是键值上下文。
                .addNode(PLAN, AsyncNodeAction.node_async(state -> Map.of( // 注册规划节点。
                    "route", planRound.apply(state.<String>value("runId").orElseThrow()) // 读 runId，执行业务规划，写回路由结果。
                )))
                .addNode(EXECUTE, AsyncNodeAction.node_async(state -> Map.of( // 注册执行节点。
                    "route", executeRound.apply(state.<String>value("runId").orElseThrow()) // 读同一个 runId，业务层决定下一跳。
                )))
                .addNode(FINISH, AsyncNodeAction.node_async(state -> Map.of("completed", true))) // 收口节点写完成标记。
                .addEdge(StateGraph.START, PLAN) // 从 START 首先进入规划。
                .addConditionalEdges( // LangGraph4j API：PLAN 后按照 route 值选择下一节点。
                    PLAN,
                    route(), // 条件函数，从 State 取 route。
                    Map.of(ROUTE_EXECUTE, EXECUTE, ROUTE_FINISH, FINISH) // route 文本到节点名的显式白名单。
                )
                .addConditionalEdges( // EXECUTE 后同样按 route 选择。
                    EXECUTE,
                    route(),
                    Map.of(ROUTE_PLAN, PLAN, ROUTE_FINISH, FINISH) // 这里的 EXECUTE -> PLAN 就是循环。
                )
                .addEdge(FINISH, StateGraph.END) // 收口后进入 END。
                .compile(); // 编译图。
        } catch (Exception exception) {
            throw new IllegalStateException("failed to build LangGraph agent workflow", exception); // 拓扑错误启动即失败。
        }
    }

    void run(String runId) { // 对外入口。
        graph.invoke(Map.of("runId", runId)); // 以 runId 初始化 State，然后让图自己循环到 END。
    }

    private static AsyncEdgeAction<AgentState> route() { // 条件边函数工厂。
        return AsyncEdgeAction.edge_async( // LangGraph4j API：创建异步边选择器。
            state -> state.<String>value("route").orElse(ROUTE_FINISH) // route 缺失时失败闭合到 FINISH。
        );
    }
}
```

这个图的拓扑为：

```mermaid
flowchart LR
    S([START]) --> P[plan_round]
    P -->|EXECUTE| X[execute_and_verify]
    P -->|FINISH| F[finish]
    X -->|PLAN| P
    X -->|FINISH| F
    F --> E([END])
```

注意：`planRound`、`executeRound` 只是把既有安全业务服务包进图节点；图本身不拥有执行权限，也不允许模型决定任意节点名称。`Map.of` 中的 route 值只能映射到显式列出的白名单。
