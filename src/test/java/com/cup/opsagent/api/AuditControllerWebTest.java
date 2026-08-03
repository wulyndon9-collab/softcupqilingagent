package com.cup.opsagent.api;

import com.cup.opsagent.audit.AuditLogService;
import com.cup.opsagent.audit.AuditEvent;
import com.cup.opsagent.audit.AuditEventType;
import com.cup.opsagent.auth.ActorResolver;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.blankOrNullString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

@SpringBootTest
@AutoConfigureMockMvc
class AuditControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditLogService auditLogService;

    @Test
    void shouldReturnTraceIntegrity() throws Exception {
        String traceId = auditLogService.startTrace("检查系统负载").getTraceId();

        mockMvc.perform(get("/api/audit/traces/{traceId}/integrity", traceId)
                        .header(ActorResolver.ACTOR_ID_HEADER, "auditor-1")
                        .header(ActorResolver.ACTOR_ROLES_HEADER, "AUDITOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.traceId").value(traceId))
                .andExpect(jsonPath("$.found").value(true))
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.eventCount").value(1))
                .andExpect(jsonPath("$.lastEventHash", not(blankOrNullString())));
    }

    @Test
    void shouldReturnMissingTraceIntegrity() throws Exception {
        mockMvc.perform(get("/api/audit/traces/{traceId}/integrity", "missing-trace")
                        .header(ActorResolver.ACTOR_ID_HEADER, "auditor-1")
                        .header(ActorResolver.ACTOR_ROLES_HEADER, "AUDITOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.traceId").value("missing-trace"))
                .andExpect(jsonPath("$.found").value(false))
                .andExpect(jsonPath("$.valid").value(false))
                .andExpect(jsonPath("$.failureReason").value("trace not found"));
    }

    @Test
    void shouldReturnBoundedAuditTracePage() throws Exception {
        String traceId = auditLogService.startTrace("分页审计").getTraceId();

        mockMvc.perform(get("/api/audit/traces")
                        .queryParam("page", "0")
                        .queryParam("size", "1")
                        .header(ActorResolver.ACTOR_ID_HEADER, "auditor-page")
                        .header(ActorResolver.ACTOR_ROLES_HEADER, "AUDITOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].traceId").value(traceId));
    }

    @Test
    void shouldReturnReadOnlyAutomaticTraceback() throws Exception {
        String traceId = auditLogService.startTrace("diagnose model outage").getTraceId();
        auditLogService.append(traceId, AuditEvent.failure(traceId, AuditEventType.LLM_PROVIDER_RETRY_EXHAUSTED,
                Map.of("providerErrorCode", "LLM_PROVIDER_TIMEOUT"), "provider timed out"));

        mockMvc.perform(get("/api/audit/traces/{traceId}/retrospective", traceId)
                        .header(ActorResolver.ACTOR_ID_HEADER, "auditor-1")
                        .header(ActorResolver.ACTOR_ROLES_HEADER, "AUDITOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.traceId").value(traceId))
                .andExpect(jsonPath("$.status").value("FAILURE_LOCATED"))
                .andExpect(jsonPath("$.failurePhase").value("MODEL_PROVIDER"))
                .andExpect(jsonPath("$.failureEventType").value("LLM_PROVIDER_RETRY_EXHAUSTED"));
    }
}
