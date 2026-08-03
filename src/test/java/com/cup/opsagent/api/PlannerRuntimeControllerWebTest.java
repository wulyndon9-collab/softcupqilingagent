package com.cup.opsagent.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "ops-agent.planner.runtime-switch-enabled=true")
@AutoConfigureMockMvc
class PlannerRuntimeControllerWebTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void shouldExposeNonSecretRuntimeEvidence() throws Exception {
        mockMvc.perform(get("/api/system/planner"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeMode").value("DEMO"))
                .andExpect(jsonPath("$.generation").isNumber())
                .andExpect(jsonPath("$.realModeReady").value(false))
                .andExpect(jsonPath("$.apiKeyConfigured").value(false))
                .andExpect(content().string(not(containsString("apiKey\":"))));
    }

    @Test
    void shouldRequireAdministrativeConfigurationPermission() throws Exception {
        mockMvc.perform(put("/api/system/planner")
                        .header("X-Actor-Id", "operator-1")
                        .header("X-Actor-Roles", "OPERATOR")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"DEMO\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    @Test
    void shouldAllowIdempotentDemoActivationAndRejectUnconfiguredRealMode() throws Exception {
        mockMvc.perform(put("/api/system/planner")
                        .header("X-Actor-Id", "admin-1")
                        .header("X-Actor-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"DEMO\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeMode").value("DEMO"));

        mockMvc.perform(put("/api/system/planner")
                        .header("X-Actor-Id", "admin-1")
                        .header("X-Actor-Roles", "ADMIN")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"REAL_LLM\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STATE_CONFLICT"));

        mockMvc.perform(get("/api/system/planner"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeMode").value("DEMO"))
                .andExpect(jsonPath("$.generation").value(1));
    }
}
