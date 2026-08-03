package com.cup.opsagent.agent.core;

import org.bsc.langgraph4j.CompiledGraph;
import org.bsc.langgraph4j.StateGraph;
import org.bsc.langgraph4j.action.AsyncEdgeAction;
import org.bsc.langgraph4j.action.AsyncNodeAction;
import org.bsc.langgraph4j.state.AgentState;

import java.util.Map;
import java.util.function.Function;

/**
 * Stateful outer control-flow for one SafeOps request.
 * Domain services remain the only place that can authorize or execute tools.
 */
final class LangGraphAgentWorkflow {

    static final String PLAN = "plan_round";
    static final String EXECUTE = "execute_and_verify";
    static final String FINISH = "finish";
    static final String ROUTE_PLAN = "PLAN";
    static final String ROUTE_EXECUTE = "EXECUTE";
    static final String ROUTE_FINISH = "FINISH";

    private final CompiledGraph<AgentState> graph;

    LangGraphAgentWorkflow(Function<String, String> planRound, Function<String, String> executeRound) {
        try {
            graph = new StateGraph<AgentState>(AgentState::new)
                    .addNode(PLAN, AsyncNodeAction.node_async(state -> Map.of(
                            "route", planRound.apply(state.<String>value("runId").orElseThrow())
                    )))
                    .addNode(EXECUTE, AsyncNodeAction.node_async(state -> Map.of(
                            "route", executeRound.apply(state.<String>value("runId").orElseThrow())
                    )))
                    .addNode(FINISH, AsyncNodeAction.node_async(state -> Map.of("completed", true)))
                    .addEdge(StateGraph.START, PLAN)
                    .addConditionalEdges(PLAN, route(), Map.of(
                            ROUTE_EXECUTE, EXECUTE,
                            ROUTE_FINISH, FINISH
                    ))
                    .addConditionalEdges(EXECUTE, route(), Map.of(
                            ROUTE_PLAN, PLAN,
                            ROUTE_FINISH, FINISH
                    ))
                    .addEdge(FINISH, StateGraph.END)
                    .compile();
        } catch (Exception exception) {
            throw new IllegalStateException("failed to build LangGraph agent workflow", exception);
        }
    }

    void run(String runId) {
        graph.invoke(Map.of("runId", runId));
    }

    private static AsyncEdgeAction<AgentState> route() {
        return AsyncEdgeAction.edge_async(state -> state.<String>value("route").orElse(ROUTE_FINISH));
    }
}
