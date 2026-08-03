package com.cup.opsagent.planner.llm;

import com.cup.opsagent.rag.AuditedRagAugmentor;
import com.cup.opsagent.rag.RagAugmentationResult;
import com.cup.opsagent.rag.RagProperties;
import com.cup.opsagent.planner.llm.provider.LlmProviderException;
import org.bsc.langgraph4j.CompiledGraph;
import org.bsc.langgraph4j.StateGraph;
import org.bsc.langgraph4j.action.AsyncNodeAction;
import org.bsc.langgraph4j.state.AgentState;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The planning chain expressed as a LangGraph4j state graph:
 * retrieve trusted context -> ask the LangChain4j model -> return JSON.
 */
public final class LangGraphPlanningWorkflow {

    private static final String RETRIEVE_CONTEXT = "retrieve_context";
    private static final String ASK_MODEL = "ask_model";

    private final LlmPlannerClient client;
    private final RagProperties ragProperties;
    private final AuditedRagAugmentor ragAugmentor;
    private final CompiledGraph<AgentState> graph;

    public LangGraphPlanningWorkflow(
            LlmPlannerClient client,
            RagProperties ragProperties,
            AuditedRagAugmentor ragAugmentor
    ) {
        this.client = client;
        this.ragProperties = ragProperties == null ? new RagProperties() : ragProperties;
        this.ragAugmentor = ragAugmentor;
        try {
            this.graph = new StateGraph<AgentState>(AgentState::new)
                    .addNode(RETRIEVE_CONTEXT, AsyncNodeAction.node_async(this::retrieveContext))
                    .addNode(ASK_MODEL, AsyncNodeAction.node_async(this::askModel))
                    .addEdge(StateGraph.START, RETRIEVE_CONTEXT)
                    .addEdge(RETRIEVE_CONTEXT, ASK_MODEL)
                    .addEdge(ASK_MODEL, StateGraph.END)
                    .compile();
        } catch (Exception exception) {
            throw new IllegalStateException("failed to build LangGraph planning workflow", exception);
        }
    }

    public String createPlanJson(String userInput, String traceId) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("userInput", userInput == null ? "" : userInput);
        input.put("traceId", traceId == null ? "" : traceId);
        try {
            return graph.invoke(input)
                    .flatMap(state -> state.<String>value("planJson"))
                    .orElseThrow(() -> new IllegalStateException("LangGraph planning workflow returned no plan JSON"));
        } catch (RuntimeException exception) {
            // LangGraph executes nodes via CompletableFuture. Preserve the domain
            // exception so the existing retry/audit policy still sees provider and
            // RAG failures rather than a framework CompletionException.
            Throwable current = exception;
            while (current != null) {
                if (current instanceof LlmProviderException providerException) {
                    throw providerException;
                }
                if (current instanceof IllegalStateException stateException) {
                    throw stateException;
                }
                current = current.getCause();
            }
            throw exception;
        }
    }

    private Map<String, Object> retrieveContext(AgentState state) {
        String traceId = state.<String>value("traceId").orElse("");
        String userInput = state.<String>value("userInput").orElse("");
        if (!ragProperties.isEnabled() || ragAugmentor == null || traceId.isBlank()) {
            return Map.of("ragContext", "");
        }
        RagAugmentationResult result = ragAugmentor.augment(traceId, userInput);
        return Map.of("ragContext", result.context());
    }

    private Map<String, Object> askModel(AgentState state) {
        String userInput = state.<String>value("userInput").orElse("");
        String context = state.<String>value("ragContext").orElse("");
        String json = context.isBlank() ? client.createPlanJson(userInput) : client.createPlanJson(userInput, context);
        return Map.of("planJson", json);
    }
}
