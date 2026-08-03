package com.cup.opsagent.api;

import com.cup.opsagent.audit.AuditLogService;
import com.cup.opsagent.auth.ActorResolver;
import com.cup.opsagent.execution.ExecutionRecord;
import com.cup.opsagent.execution.ExecutionRepository;
import com.cup.opsagent.execution.ExecutionStatus;
import com.cup.opsagent.tool.core.ToolIdempotency;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "ops-agent.execution.worker.enabled=false")
class ExecutionControllerWebTest {

    private static final Instant NOW = Instant.parse("2026-07-14T08:30:00Z");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ExecutionRepository repository;

    @Autowired
    private AuditLogService auditLogService;

    @Test
    void getAndCancelRequireExecutorPermission() throws Exception {
        ExecutionRecord pending = pending(ToolIdempotency.SAFE_RETRY);

        mockMvc.perform(get("/api/executions/{executionId}", pending.executionId())
                        .header(ActorResolver.ACTOR_ID_HEADER, "executor-b")
                        .header(ActorResolver.ACTOR_ROLES_HEADER, "EXECUTOR"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/executions/{executionId}", pending.executionId())
                        .header(ActorResolver.ACTOR_ID_HEADER, "operator-a")
                        .header(ActorResolver.ACTOR_ROLES_HEADER, "OPERATOR"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));

        mockMvc.perform(post("/api/executions/{executionId}/cancel", pending.executionId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(ActorResolver.ACTOR_ID_HEADER, "executor-a")
                        .header(ActorResolver.ACTOR_ROLES_HEADER, "EXECUTOR")
                        .content("{\"reason\":\"operator cancelled queued work\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.executionId").value(pending.executionId()))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void onlyHumanRecoveryAdministratorCanResolveRunningCancellationUncertainty() throws Exception {
        ExecutionRecord running = pending(ToolIdempotency.NON_IDEMPOTENT);
        repository.claim(running.executionId(), "worker-1", NOW, NOW.plusSeconds(30)).orElseThrow();
        repository.markRunning(running.executionId(), "worker-1", NOW);
        repository.requestCancellation(running.executionId(), "cancel during side effect", NOW.plusSeconds(1));

        mockMvc.perform(post("/api/executions/{executionId}/recover", running.executionId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(ActorResolver.ACTOR_ID_HEADER, "service-admin")
                        .header(ActorResolver.ACTOR_TYPE_HEADER, "SYSTEM")
                        .header(ActorResolver.ACTOR_ROLES_HEADER, "ADMIN")
                        .content("{\"resolution\":\"CONFIRMED_FAILED\",\"reason\":\"target confirms no change\"}"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/executions/{executionId}/recover", running.executionId())
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(ActorResolver.ACTOR_ID_HEADER, "human-admin")
                        .header(ActorResolver.ACTOR_ROLES_HEADER, "ADMIN")
                        .content("{\"resolution\":\"CONFIRMED_FAILED\",\"reason\":\"target confirms no change\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.verified").value(false))
                .andExpect(jsonPath("$.failureCode").value("MANUAL_RECOVERY"));
    }

    private ExecutionRecord pending(ToolIdempotency idempotency) {
        String traceId = auditLogService.startTrace("execution API test").getTraceId();
        ExecutionRecord record = new ExecutionRecord(
                "execution-" + UUID.randomUUID(), "key-" + UUID.randomUUID(), "lease-" + UUID.randomUUID(),
                "approval-" + UUID.randomUUID(), traceId, "a".repeat(64), "restart_service",
                Map.of("serviceName", "nginx"), idempotency, ExecutionStatus.PENDING, "", null, null,
                NOW, NOW, null, null, null, null, "", "", "");
        return repository.createOrGet(record);
    }
}
