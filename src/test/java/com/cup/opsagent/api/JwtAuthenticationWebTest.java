package com.cup.opsagent.api;

import com.cup.opsagent.approval.ApprovalRecord;
import com.cup.opsagent.approval.ApprovalService;
import com.cup.opsagent.auth.ActorResolver;
import com.cup.opsagent.tool.core.RiskLevel;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "management.endpoints.web.exposure.include=health,info,prometheus",
        "management.endpoint.health.probes.enabled=true"
})
@AutoConfigureMockMvc
@AutoConfigureObservability
@ActiveProfiles("jwt-auth")
class JwtAuthenticationWebTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private ApprovalService approvalService;

    @MockBean
    private JwtDecoder jwtDecoder;

    @Test
    void shouldAllowHealthWithoutAuthentication() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk());
    }

    @Test
    void shouldProtectPrometheusWithDedicatedScope() throws Exception {
        mockMvc.perform(get("/actuator/prometheus"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/actuator/prometheus").with(jwt()))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/actuator/prometheus").with(jwt()
                        .authorities(new SimpleGrantedAuthority("SCOPE_metrics.read"))))
                .andExpect(status().isOk());
    }

    @Test
    void shouldRejectApiRequestWithoutJwtEvenWhenActorHeadersAreForged() throws Exception {
        mockMvc.perform(get("/api/approvals")
                        .header(ActorResolver.ACTOR_ID_HEADER, "forged-admin")
                        .header(ActorResolver.ACTOR_ROLES_HEADER, "ADMIN"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void shouldUseVerifiedJwtClaimsInsteadOfForgedHeaders() throws Exception {
        ApprovalRecord approval = approvalService.requestApproval(
                "trace-jwt-auth",
                "step-1",
                "requester-jwt",
                "restart_service",
                Map.of("serviceName", "nginx"),
                RiskLevel.MEDIUM,
                "requires approval"
        );

        mockMvc.perform(post("/api/approvals/approve")
                        .with(jwt().jwt(token -> token
                                .subject("jwt-approver")
                                .claim("roles", List.of("APPROVER"))))
                        .header(ActorResolver.ACTOR_ID_HEADER, "forged-operator")
                        .header(ActorResolver.ACTOR_ROLES_HEADER, "OPERATOR")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("approvalId", approval.approvalId()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"));
    }
}
