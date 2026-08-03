package com.cup.opsagent.api;

import com.cup.opsagent.executor.CommandRunner;
import com.cup.opsagent.auth.ActorResolver;
import com.cup.opsagent.tool.core.ToolExecutionResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Map;

import static org.hamcrest.Matchers.blankOrNullString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AgentControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private CommandRunner commandRunner;

    private String originalOsName;

    @BeforeEach
    void stubCommandExecution() {
        originalOsName = System.getProperty("os.name");
        System.setProperty("os.name", "Linux");
        when(commandRunner.run(anyString(), any(), anyMap(), any()))
                .thenAnswer(invocation -> new ToolExecutionResult(
                        invocation.getArgument(0), true, "load average: 0.10, 0.20, 0.30", "",
                        0, 1, Instant.parse("2026-07-11T00:00:00Z")));
    }

    @AfterEach
    void restoreOperatingSystemName() {
        if (originalOsName == null) {
            System.clearProperty("os.name");
        } else {
            System.setProperty("os.name", originalOsName);
        }
    }

    @Test
    void shouldHandleReadOnlyAgentRequest() throws Exception {
        mockMvc.perform(post("/api/agent/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(ActorResolver.ACTOR_ID_HEADER, "operator-1")
                        .header(ActorResolver.ACTOR_ROLES_HEADER, "OPERATOR")
                        .content(json(Map.of(
                                "message", "health check",
                                "sessionId", "session-web-1",
                                "userId", "operator-1"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.traceId", not(blankOrNullString())))
                .andExpect(jsonPath("$.status").value("SUCCESS"))
                .andExpect(jsonPath("$.planning.mode").value("DEMO"))
                .andExpect(jsonPath("$.planning.generation").isNumber())
                .andExpect(jsonPath("$.orchestration.roundsCompleted").value(1))
                .andExpect(jsonPath("$.orchestration.maxRounds").value(4))
                .andExpect(jsonPath("$.orchestration.totalSteps").value(2))
                .andExpect(jsonPath("$.orchestration.maxTotalSteps").value(20))
                .andExpect(jsonPath("$.orchestration.terminationReason").value("GOAL_COMPLETE"))
                .andExpect(jsonPath("$.steps[0].toolName").value("get_system_load"));
    }

    @Test
    void shouldReturnWaitingApprovalForServiceRestart() throws Exception {
        mockMvc.perform(post("/api/agent/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(ActorResolver.ACTOR_ID_HEADER, "operator-2")
                        .header(ActorResolver.ACTOR_ROLES_HEADER, "OPERATOR")
                        .content(json(Map.of(
                                "message", "restart nginx",
                                "sessionId", "session-web-2",
                                "userId", "operator-2"
                        ))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.traceId", not(blankOrNullString())))
                .andExpect(jsonPath("$.status").value("WAITING_APPROVAL"))
                .andExpect(jsonPath("$.answer").value(org.hamcrest.Matchers.containsString("approvalId=")))
                .andExpect(jsonPath("$.steps[0].toolName").value("restart_service"))
                .andExpect(jsonPath("$.steps[0].arguments.serviceName").value("nginx"))
                .andExpect(jsonPath("$.steps[0].reason").value("重启服务属于中风险操作，必须进入审批流程"))
                .andExpect(jsonPath("$.steps[0].executed").value(false));
    }

    @Test
    void shouldRejectBlankMessage() throws Exception {
        mockMvc.perform(post("/api/agent/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(ActorResolver.ACTOR_ID_HEADER, "operator-3")
                        .header(ActorResolver.ACTOR_ROLES_HEADER, "OPERATOR")
                        .content(json(Map.of(
                                "message", " ",
                                "sessionId", "session-web-3",
                                "userId", "operator-3"
                        ))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.message").value("message must not be blank"));
    }

    @Test
    void shouldRejectOversizedPlannerInputBeforePlanning() throws Exception {
        mockMvc.perform(post("/api/agent/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header(ActorResolver.ACTOR_ID_HEADER, "operator-oversized")
                        .content(json(Map.of("message", "x".repeat(20_001), "sessionId", "session-size-1"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details.message").value("message must not exceed 20000 characters"));
    }

    private String json(Object value) throws Exception {
        return objectMapper.writeValueAsString(value);
    }
}
