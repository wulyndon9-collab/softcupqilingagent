package com.cup.opsagent.safety;

import com.cup.opsagent.safety.intent.IntentSafetyDecision;
import com.cup.opsagent.safety.intent.IntentSafetyDecisionType;
import com.cup.opsagent.safety.intent.IntentSafetyValidator;
import com.cup.opsagent.safety.validation.SchemaValidationResult;
import com.cup.opsagent.safety.validation.ToolSchemaValidator;
import com.cup.opsagent.safety.validation.ToolArgumentValidator;
import com.cup.opsagent.safety.validation.ToolArgumentValidationResult;
import com.cup.opsagent.tool.core.RiskLevel;
import com.cup.opsagent.tool.core.ToolCall;
import com.cup.opsagent.tool.core.ToolDefinition;
import com.cup.opsagent.tool.core.ToolRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

@Component
public class SafetyOrchestrator {

    private final ToolRegistry toolRegistry;
    private final ToolSchemaValidator schemaValidator;
    private final IntentSafetyValidator intentSafetyValidator;
    private final ToolArgumentValidator argumentValidator;
    private final PolicyEngine policyEngine;

    @Autowired
    public SafetyOrchestrator(
            ToolRegistry toolRegistry,
            ToolSchemaValidator schemaValidator,
            IntentSafetyValidator intentSafetyValidator,
            ToolArgumentValidator argumentValidator,
            PolicyEngine policyEngine
    ) {
        this.toolRegistry = toolRegistry;
        this.schemaValidator = schemaValidator;
        this.intentSafetyValidator = intentSafetyValidator;
        this.argumentValidator = argumentValidator;
        this.policyEngine = policyEngine;
    }

    public SafetyOrchestrator(ToolRegistry toolRegistry, PolicyEngine policyEngine) {
        this(toolRegistry, new ToolSchemaValidator(), new IntentSafetyValidator(), new ToolArgumentValidator(), policyEngine);
    }

    public PolicyDecision check(String userInput, ToolCall toolCall) {
        return checkDetailed(userInput, toolCall).policyDecision();
    }

    public SafetyEvaluation checkDetailed(String userInput, ToolCall toolCall) {
        Optional<ToolDefinition> optionalDefinition = toolCall == null
                ? Optional.empty() : toolRegistry.findDefinition(toolCall.toolName());
        ToolDefinition definition = optionalDefinition.orElse(null);
        SchemaValidationResult schema = schemaValidator.validate(
                definition,
                toolCall == null ? java.util.Map.of() : toolCall.arguments()
        );
        if (!schema.valid()) {
            PolicyDecision blocked = PolicyDecision.block(
                    RiskLevel.HIGH,
                    String.join("; ", schema.reasons()),
                    schema.ruleIds().stream().map(id -> new PolicyHit(id, "HIGH", "schema validation rejected the call")).toList(),
                    List.of("use only the server-published tool schema")
            );
            return new SafetyEvaluation(schema, null, null, blocked);
        }

        IntentSafetyDecision intent = intentSafetyValidator.validate(userInput, toolCall, definition);
        if (intent.decision() == IntentSafetyDecisionType.DENY) {
            PolicyDecision blocked = PolicyDecision.block(
                    intent.effectiveRisk(),
                    String.join("; ", intent.reasons()),
                    intent.matchedRuleIds().stream()
                            .map(id -> new PolicyHit(id, intent.effectiveRisk().name(), "intent safety rule matched"))
                            .toList(),
                    List.of("request a bounded registered operation instead of shell or destructive behavior")
            );
            return new SafetyEvaluation(schema, intent, null, blocked);
        }

        ToolArgumentValidationResult arguments = argumentValidator.validate(definition, toolCall.arguments());
        if (!arguments.valid()) {
            PolicyDecision blocked = PolicyDecision.block(
                    max(intent.effectiveRisk(), RiskLevel.HIGH),
                    String.join("; ", arguments.reasons()),
                    arguments.ruleIds().stream()
                            .map(id -> new PolicyHit(id, "HIGH", "tool argument rule matched"))
                            .toList(),
                    List.of("use only arguments valid for the selected registered operation")
            );
            return new SafetyEvaluation(schema, intent, arguments, blocked);
        }

        PolicyContext context = PolicyContext.of(userInput, toolCall, optionalDefinition);
        PolicyDecision policy = policyEngine.evaluate(context);
        RiskLevel effectiveRisk = max(intent.effectiveRisk(), policy.riskLevel());
        if (policy.type() == PolicyDecisionType.BLOCK) {
            policy = PolicyDecision.block(effectiveRisk, policy.reason(), policy.violatedPolicies(), policy.suggestions());
        } else if (policy.type() == PolicyDecisionType.WAITING_APPROVAL
                || intent.decision() == IntentSafetyDecisionType.REQUIRE_APPROVAL) {
            policy = PolicyDecision.waitingApproval(effectiveRisk,
                    policy.type() == PolicyDecisionType.WAITING_APPROVAL ? policy.reason() : String.join("; ", intent.reasons()),
                    policy.suggestions());
        } else {
            policy = PolicyDecision.allow(effectiveRisk, policy.reason());
        }
        return new SafetyEvaluation(schema, intent, arguments, policy);
    }

    private RiskLevel max(RiskLevel first, RiskLevel second) {
        if (first == null) {
            return second == null ? RiskLevel.CRITICAL : second;
        }
        if (second == null) {
            return first;
        }
        return first.ordinal() >= second.ordinal() ? first : second;
    }
}
