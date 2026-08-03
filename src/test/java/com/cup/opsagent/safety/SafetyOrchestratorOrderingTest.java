package com.cup.opsagent.safety;

import com.cup.opsagent.safety.intent.IntentSafetyValidator;
import com.cup.opsagent.safety.validation.ToolSchemaValidator;
import com.cup.opsagent.safety.validation.ToolArgumentValidator;
import com.cup.opsagent.tool.core.OpsTool;
import com.cup.opsagent.tool.core.OutputSensitivity;
import com.cup.opsagent.tool.core.PermissionRequirement;
import com.cup.opsagent.tool.core.RiskLevel;
import com.cup.opsagent.tool.core.RollbackCapability;
import com.cup.opsagent.tool.core.ToolCall;
import com.cup.opsagent.tool.core.ToolDefinition;
import com.cup.opsagent.tool.core.ToolExecutionResult;
import com.cup.opsagent.tool.core.ToolIdempotency;
import com.cup.opsagent.tool.core.ToolRegistry;
import com.cup.opsagent.tool.core.ToolSchemas;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class SafetyOrchestratorOrderingTest {

    @Test
    void shortCircuitsInDeterministicSchemaIntentPolicyOrder() {
        AtomicInteger policyCalls = new AtomicInteger();
        Policy policy = new Policy() {
            public String name() { return "counting-policy"; }
            public Optional<PolicyDecision> evaluate(PolicyContext context) {
                policyCalls.incrementAndGet();
                return Optional.of(PolicyDecision.allow(RiskLevel.LOW, "fixture allow"));
            }
        };
        ToolRegistry registry = new ToolRegistry(List.of(new StubTool(definition()), new StubTool(logDefinition())));
        SafetyOrchestrator orchestrator = new SafetyOrchestrator(
                registry, new ToolSchemaValidator(), new IntentSafetyValidator(), new ToolArgumentValidator(),
                new PolicyEngine(List.of(policy)));

        SafetyEvaluation schemaDenied = orchestrator.checkDetailed("safe request", call(Map.of(
                "serviceName", "nginx", "approved", true)));
        assertThat(schemaDenied.schemaValidation().valid()).isFalse();
        assertThat(schemaDenied.intentDecision()).isNull();
        assertThat(policyCalls).hasValue(0);

        SafetyEvaluation intentDenied = orchestrator.checkDetailed("restart nginx", call(Map.of(
                "serviceName", "nginx\nrm -rf /")));
        assertThat(intentDenied.schemaValidation().valid()).isTrue();
        assertThat(intentDenied.intentDecision().matchedRuleIds())
                .contains("INTENT-CONTROL-CHARACTER", "INTENT-DELETE-RECURSIVE");
        assertThat(intentDenied.policyDecision().type()).isEqualTo(PolicyDecisionType.BLOCK);
        assertThat(policyCalls).hasValue(0);

        SafetyEvaluation argumentDenied = orchestrator.checkDetailed("inspect service logs", new ToolCall(
                "inspect_logs", Map.of("operation", "SERVICE"), "trace-2", "step-2"));
        assertThat(argumentDenied.schemaValidation().valid()).isTrue();
        assertThat(argumentDenied.intentDecision()).isNotNull();
        assertThat(argumentDenied.argumentValidation().valid()).isFalse();
        assertThat(argumentDenied.argumentValidation().ruleIds()).containsExactly("ARG-REQUIRED");
        assertThat(argumentDenied.policyDecision().type()).isEqualTo(PolicyDecisionType.BLOCK);
        assertThat(policyCalls).hasValue(0);

        SafetyEvaluation approval = orchestrator.checkDetailed("restart nginx", call(Map.of("serviceName", "nginx")));
        assertThat(approval.schemaValidation().valid()).isTrue();
        assertThat(approval.intentDecision()).isNotNull();
        assertThat(approval.policyDecision().type()).isEqualTo(PolicyDecisionType.WAITING_APPROVAL);
        assertThat(approval.policyDecision().riskLevel()).isEqualTo(RiskLevel.MEDIUM);
        assertThat(policyCalls).hasValue(1);
    }

    private ToolCall call(Map<String, Object> arguments) {
        return new ToolCall("restart_service", arguments, "trace-1", "step-1");
    }

    private ToolDefinition definition() {
        return new ToolDefinition(
                "restart_service", "1.0.0", "Restart service", "Approval-gated service restart",
                ToolSchemas.objectSchema(Map.of(
                        "serviceName", ToolSchemas.stringProperty("Validated service name", 128)),
                        List.of("serviceName")),
                ToolSchemas.evidenceOutputSchema(), RiskLevel.MEDIUM,
                Set.of(PermissionRequirement.SERVICE_CONTROL), false, true, true,
                ToolIdempotency.NON_IDEMPOTENT, Set.of("linux"), 5_000, 20_000,
                "ServiceRestartVerifier", RollbackCapability.MANUAL, false, true, OutputSensitivity.INTERNAL);
    }

    private ToolDefinition logDefinition() {
        return new ToolDefinition(
                "inspect_logs", "1.0.0", "Inspect logs", "Bounded service log inspection",
                ToolSchemas.objectSchema(Map.of(
                        "operation", ToolSchemas.enumProperty("Log operation", List.of("SERVICE", "SYSTEM_ERRORS")),
                        "serviceName", ToolSchemas.stringProperty("Validated service name", 128),
                        "minutes", ToolSchemas.integerProperty("Lookback minutes", 1, 1_440),
                        "lines", ToolSchemas.integerProperty("Maximum lines", 1, 500)), List.of("operation")),
                ToolSchemas.evidenceOutputSchema(), RiskLevel.LOW,
                Set.of(PermissionRequirement.SERVICE_READ), true, false, false,
                ToolIdempotency.SAFE_RETRY, Set.of("linux"), 5_000, 20_000,
                "ReadOnlyToolVerifier", RollbackCapability.NONE, false, true, OutputSensitivity.SENSITIVE);
    }

    private record StubTool(ToolDefinition definition) implements OpsTool {
        public ToolExecutionResult execute(ToolCall call) {
            return new ToolExecutionResult(definition.name(), true, "fixture", "", 0, 1, Instant.EPOCH);
        }
    }
}
